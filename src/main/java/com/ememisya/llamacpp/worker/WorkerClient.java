package com.ememisya.llamacpp.worker;

import com.ememisya.llamacpp.NativeLibraryLoader;
import com.ememisya.llamacpp.SpringLlamaCppApplication;
import com.ememisya.llamacpp.jni.NativeBridge;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.LongConsumer;

/** One lazy child process. A failed process is never restarted with stale native pointers. */
public final class WorkerClient implements AutoCloseable {
    /** Signals transport loss to each caller. */
    private static final Wire.Frame LOST = new Wire.Frame(0, Wire.Kind.ERROR, new byte[0]);
    /** Per-operation ordered token previews and results. */
    private final Map<Integer, BlockingQueue<Wire.Frame>> pending = new ConcurrentHashMap<>();
    /** Unique in-flight request numbers. */
    private final AtomicInteger sequence = new AtomicInteger();
    /** Worker resident memory notifications. */
    private final LongConsumer memory;
    /** Child process handle, absent until first inference. */
    private Process child;
    /** Only the child knows the one-time pipe secret. */
    private Socket socket;
    /** Connection to the current generation of handles. */
    private Wire wire;
    /** Once closed, every outstanding call fails and this instance becomes unusable. */
    private volatile boolean closed;
    /** Worker logging configuration, applied before initialization. */
    private String logLevel = "OFF";

    /**
     * Configure a direct callback without using a request-bound Spring proxy on the reader.
     * @param memory resident memory observer
     */
    public WorkerClient(final LongConsumer memory) {
        this.memory = memory;
    }

    /** @return bridge backed by this process alone */
    public NativeBridge bridge() {
        return (NativeBridge) Proxy.newProxyInstance(NativeBridge.class.getClassLoader(),
                new Class<?>[]{NativeBridge.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    case "toString" -> "Session JNI worker";
                    case "setLogLevel" -> {
                        logLevel = (String) args[0];
                        yield null;
                    }
                    case "initBackend" -> null; // Lazy startup.
                    case "freeBackend" -> {
                        close();
                        yield null;
                    }
                    default -> invoke(method, args);
                });
    }

    /** @return whether this worker can no longer accept native calls */
    public boolean isClosed() {
        return closed;
    }

    /**
     * Works with the development classpath, Maven tests and the executable Boot archive.
     * @return child JVM process
     */
    private Process launch() throws IOException {
        final String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        final String classpath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        final ProcessBuilder builder = classpath.endsWith(".jar") && !classpath.contains(File.pathSeparator)
                ? new ProcessBuilder(java, "-jar", classpath, "--jni-worker")
                : new ProcessBuilder(java, "-cp", classpath, SpringLlamaCppApplication.class.getName(), "--jni-worker");
        return builder.redirectOutput(ProcessBuilder.Redirect.INHERIT)
                .redirectError(ProcessBuilder.Redirect.INHERIT).start();
    }

    /**
     * Never expose native handles on a public listener. The parent accepts only its child.
     * @return authenticated worker connection
     */
    private synchronized Wire connection() {
        if (closed) {
            throw unavailable();
        }
        if (wire != null) {
            return wire;
        }
        try (var listener = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            final Path libraries = NativeLibraryLoader.directory();
            final String token = UUID.randomUUID().toString();
            child = launch();
            try (var setup = new DataOutputStream(child.getOutputStream())) {
                setup.writeInt(listener.getLocalPort());
                setup.writeUTF(token);
                setup.writeUTF(libraries.toString());
                setup.writeUTF(logLevel);
            }
            listener.setSoTimeout(15000);
            socket = listener.accept();
            socket.setSoTimeout(5000);
            if (!token.equals(new DataInputStream(socket.getInputStream()).readUTF())) {
                throw new IOException("Unexpected worker connection");
            }
            socket.setSoTimeout(0);
            attach(socket);
            return wire;
        } catch (final Exception failure) {
            close();
            throw new IllegalStateException("Could not start the session inference worker", failure);
        }
    }

    /**
     * Start dispatching replies on the authenticated connection.
     * @param connection socket owned by this client until shutdown
     */
    synchronized void attach(final Socket connection) throws IOException {
        socket = connection;
        wire = new Wire(connection);
        final Thread reader = new Thread(this::read, "jni-replies-" + connection.getPort());
        reader.setDaemon(true);
        reader.start();
    }

    /** Dispatch worker frames without executing user callbacks on this thread. */
    private void read() {
        try {
            while (!closed) {
                final var frame = wire.read();
                if (frame.kind() == Wire.Kind.MEMORY) {
                    memory.accept((Long) Wire.decode(frame.body(), long.class));
                } else {
                    final var queue = pending.get(frame.id());
                    if (queue != null) {
                        queue.add(frame);
                    }
                }
            }
        } catch (final IOException disconnected) {
            // The process may have been terminated by an allocation failure or logout.
        } finally {
            close();
        }
    }

    /**
     * Encode a method from the fixed JNI interface, omitting the local callback bodies.
     * @param method allowlisted bridge method
     * @param args method arguments
     * @return encoded method call
     */
    private static byte[] request(final Method method, final Object[] args) throws IOException {
        final var bytes = new ByteArrayOutputStream();
        try (var output = new DataOutputStream(bytes)) {
            output.writeUTF(method.getName());
            for (final Object arg : args) {
                output.writeBoolean(arg != null);
                if (arg != null && !(arg instanceof Consumer<?>) && !(arg instanceof IntConsumer)) {
                    final byte[] data = Wire.encode(arg);
                    output.writeInt(data.length);
                    output.write(data);
                }
            }
        }
        return bytes.toByteArray();
    }

    /**
     * Await terminal acknowledgement even after cancellation so handles remain pinned during JNI work.
     * @param method allowlisted bridge method
     * @param args method arguments
     * @return decoded JNI result
     */
    @SuppressWarnings("unchecked")
    private Object invoke(final Method method, final Object[] args) {
        final int id = sequence.incrementAndGet();
        final BlockingQueue<Wire.Frame> queue = new LinkedBlockingQueue<>();
        pending.put(id, queue);
        boolean interrupted = false;
        RuntimeException callbackFailure = null;
        try {
            final Wire channel = connection();
            channel.send(id, Wire.Kind.CALL, request(method, args));
            while (true) {
                final Wire.Frame frame;
                try {
                    frame = queue.take();
                } catch (final InterruptedException canceled) {
                    interrupted = true;
                    channel.send(id, Wire.Kind.INTERRUPT, new byte[0]);
                    continue;
                }
                if (frame == LOST) {
                    throw unavailable();
                }
                if (frame.kind() == Wire.Kind.SUCCESS || frame.kind() == Wire.Kind.ERROR) {
                    // The worker may acknowledge a failed callback with cancellation.
                    // Propagate the initiating error once native work has stopped.
                    if (callbackFailure != null) {
                        throw callbackFailure;
                    }
                    if (frame.kind() == Wire.Kind.ERROR) {
                        throw Wire.JSON.readValue(frame.body(), WorkerFailure.class).exception();
                    }
                    return Wire.decode(frame.body(), method.getReturnType());
                }
                if (!interrupted && callbackFailure == null) {
                    final Object callback = args[args.length - 1];
                    try {
                        if (frame.kind() == Wire.Kind.PIECE) {
                            ((Consumer<byte[]>) callback).accept(frame.body());
                        } else if (frame.kind() == Wire.Kind.STEP) {
                            ((IntConsumer) callback).accept((Integer) Wire.decode(frame.body(), int.class));
                        }
                    } catch (final RuntimeException failure) {
                        callbackFailure = failure;
                        channel.send(id, Wire.Kind.INTERRUPT, new byte[0]);
                    }
                }
            }
        } catch (final IOException disconnected) {
            close();
            throw unavailable();
        } finally {
            pending.remove(id);
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /**
     * An abrupt exit may be GPU exhaustion or a different native failure.
     * @return retryable worker failure
     */
    private static IllegalStateException unavailable() {
        return new IllegalStateException("Inference worker stopped. Check available GPU memory and retry.");
    }

    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        pending.values().forEach(queue -> queue.add(LOST));
        if (socket != null) {
            try {
                socket.close();
            } catch (final IOException disconnected) {
                // Already disconnected.
            }
        }
        if (child != null) {
            try {
                if (!child.waitFor(1500, TimeUnit.MILLISECONDS)) {
                    child.destroyForcibly().waitFor(2, TimeUnit.SECONDS);
                }
            } catch (final InterruptedException canceled) {
                child.destroyForcibly();
                Thread.currentThread().interrupt();
            }
        }
        memory.accept(-1);
    }
}
