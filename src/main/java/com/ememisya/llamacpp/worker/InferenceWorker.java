package com.ememisya.llamacpp.worker;

import com.ememisya.llamacpp.NativeLibraryLoader;
import com.ememisya.llamacpp.jni.LlamaCpp;
import com.ememisya.llamacpp.jni.NativeBridge;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.stream.Collectors;

/** Child JVM entry point. No Spring context, database, or HTTP listener runs here. */
public final class InferenceWorker {
    /** Only allow calls from the explicit JNI interface. */
    private static final Map<String, Method> METHODS = Arrays.stream(NativeBridge.class.getDeclaredMethods())
            .collect(Collectors.toMap(Method::getName, method -> method));
    /** Per-process JNI state. */
    private final NativeBridge llama;
    /** Process termination is the last resort when native code cannot unwind. */
    private final Runnable terminate;
    /** Concurrent model loads and speech clips are already admitted by the parent. */
    private final ExecutorService pool = Executors.newCachedThreadPool();
    /** Native resources retained between calls, explicitly released before backend teardown. */
    private final Map<Long, Runnable> releases = new ConcurrentHashMap<>();
    /** Registered before execution so cancellation cannot race thread startup. */
    private final Map<Integer, Job> jobs = new ConcurrentHashMap<>();
    /** Private parent connection. */
    private final Wire wire;

    /**
     * Bind the authenticated connection.
     * @param wire connection to the parent process
     * @param llama inference backend owned by this worker
     * @param terminate action for a lost parent or stuck native call
     */
    InferenceWorker(final Wire wire, final NativeBridge llama, final Runnable terminate) {
        this.wire = wire;
        this.llama = llama;
        this.terminate = terminate;
    }

    /** The secret and shared library path come only from the inherited input pipe. */
    public static void run() {
        try (var startup = new DataInputStream(System.in);
                var socket = new Socket(InetAddress.getLoopbackAddress(), startup.readInt())) {
            final var hello = new DataOutputStream(socket.getOutputStream());
            hello.writeUTF(startup.readUTF());
            hello.flush();
            NativeLibraryLoader.loadFrom(Path.of(startup.readUTF()));
            new InferenceWorker(new Wire(socket), new LlamaCpp(), () -> Runtime.getRuntime().halt(0))
                    .serve(startup.readUTF());
        } catch (final IOException disconnected) {
            // EOF also covers a parent that terminated without sending a shutdown signal.
        }
    }

    /**
     * Initialize once, multiplex calls until EOF, then stop without freeing live pointers.
     * @param logLevel Log level for ggml
     */
    void serve(final String logLevel) throws IOException {
        llama.setLogLevel(logLevel);
        llama.initBackend();
        LlamaCpp.setMemoryListener(() -> reportMemory(LlamaCpp.getResidentMemoryBytes()));
        try {
            while (true) {
                final Wire.Frame frame = wire.read();
                if (frame.kind() == Wire.Kind.INTERRUPT) {
                    final Job job = jobs.get(frame.id());
                    if (job != null) {
                        job.cancel();
                    }
                } else if (frame.kind() == Wire.Kind.CALL) {
                    final Job job = new Job(frame);
                    jobs.put(frame.id(), job);
                    pool.execute(job);
                }
            }
        } finally {
            LlamaCpp.setMemoryListener(null);
            pool.shutdownNow();
            try {
                if (pool.awaitTermination(1, TimeUnit.SECONDS)) {
                    releases.values().forEach(Runnable::run);
                    llama.freeBackend();
                } else {
                    terminate.run();
                }
            } catch (final InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /** @param bytes resident memory reported by the native backend */
    void reportMemory(final long bytes) {
        reply(0, Wire.Kind.MEMORY, bytes);
    }

    /**
     * Send callbacks from any native thread without interleaving frames.
     * @param id request or session identifier
     * @param kind message category
     * @param result reply value
     */
    private void reply(final int id, final Wire.Kind kind, final Object result) {
        try {
            wire.send(id, kind, Wire.encode(result));
        } catch (final IOException disconnected) {
            // The parent has closed its only connection. Terminate even if a native call is stuck.
            terminate.run();
        }
    }

    /** One call with cooperative cancellation and a terminal acknowledgement. */
    private final class Job implements Runnable {
        /** Immutable request. */
        private final Wire.Frame request;
        /** Null before and after this particular task executes. */
        private Thread thread;
        /** Remember early interruption. */
        private boolean canceled;

        /**
         * Prepare a task without acquiring a native handle.
         * @param request incoming request
         */
        Job(final Wire.Frame request) {
            this.request = request;
        }

        /** Never interrupt a thread after it has returned to the pool. */
        synchronized void cancel() {
            canceled = true;
            if (thread != null) {
                thread.interrupt();
            }
        }

        @Override
        public void run() {
            final int id = request.id();
            try (var input = new DataInputStream(new ByteArrayInputStream(request.body()))) {
                synchronized (this) {
                    thread = Thread.currentThread();
                    if (canceled) {
                        thread.interrupt();
                    }
                }
                final Method method = METHODS.get(input.readUTF());
                final var types = method.getGenericParameterTypes();
                final Object[] args = new Object[types.length];
                for (int i = 0; i < types.length; i++) {
                    if (input.readBoolean()) {
                        if (method.getParameterTypes()[i] == Consumer.class) {
                            args[i] = (Consumer<byte[]>) piece -> reply(id, Wire.Kind.PIECE, piece);
                        } else if (types[i] == IntConsumer.class) {
                            args[i] = (IntConsumer) step -> reply(id, Wire.Kind.STEP, step);
                        } else {
                            args[i] = Wire.decode(Wire.bytes(input), types[i]);
                        }
                    }
                }
                final Object result = method.invoke(llama, args);
                switch (method.getName()) {
                    case "loadModel", "loadPromptUpsampler", "loadTokenizer" ->
                        releases.put((Long) result, () -> llama.freeModel((Long) result));
                    case "loadProjector" -> releases.put((Long) result, () -> llama.freeProjector((Long) result));
                    case "freeModel", "freeProjector" -> releases.remove((Long) args[0]);
                    default -> {
                        // Contexts are local to individual native calls.
                    }
                }
                reply(id, Wire.Kind.SUCCESS, result);
            } catch (final Throwable error) {
                final Throwable cause = error instanceof InvocationTargetException ? error.getCause() : error;
                reply(id, Wire.Kind.ERROR, WorkerFailure.describe(cause));
            } finally {
                synchronized (this) {
                    thread = null;
                }
                jobs.remove(id);
            }
        }
    }
}
