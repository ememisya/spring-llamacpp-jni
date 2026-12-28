package com.ememisya.llamacpp;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Loads all native libraries required by llama.cpp from the classpath.
 *
 * <p>
 * All libraries are extracted into a single shared temporary directory so that
 * Windows, Linux, and macOS can resolve dependent libraries correctly.
 * </p>
 *
 * <p>
 * Loads the llama_jni entry point after extraction. The operating system's
 * dynamic loader resolves its dependent libraries.
 * </p>
 */
public final class NativeLibraryLoader {

    /**
     * Indicates whether native libraries have already been loaded.
     */
    private static boolean loaded = false;

    /** Shared read-only files, extracted once by the parent JVM. */
    private static Path nativeDirectory;

    /** @return the parent-owned library directory for all workers */
    public static synchronized Path directory() throws Exception {
        if (nativeDirectory == null) {
            final URL entry = NativeLibraryLoader.class.getResource("/" + System.mapLibraryName("llama_jni"));
            nativeDirectory = entry != null && "file".equals(entry.getProtocol())
                    ? Path.of(entry.toURI()).getParent() : extractLibraries(listNativeLibs());
        }
        return nativeDirectory;
    }

    /**
     * Utility class constructor.
     *
     * <p>
     * Prevents instantiation.
     * </p>
     */
    private NativeLibraryLoader() {
    }

    /**
     * Loads all native libraries found on the application classpath.
     *
     * <p>
     * Libraries are first extracted into a shared temporary directory. JNI
     * entrypoint libraries are then loaded explicitly, allowing the operating
     * system to resolve any dependencies from the same location.
     * </p>
     *
     * @throws RuntimeException if native library extraction or loading fails
     */
    public static synchronized void loadAll() {
        if (loaded) {
            return;
        }

        try {
            final Path directory = extractLibraries(listNativeLibs());
            loadFrom(directory);
        } catch (final Exception error) {
            throw new RuntimeException("Failed to load native libraries", error);
        }
    }

    /**
     * Loads only the files already extracted by the parent.
     * @param directory directory containing the extracted libraries
     */
    public static synchronized void loadFrom(final Path directory) {
        try {
            System.load(directory.resolve(System.mapLibraryName("llama_jni")).toString());
            if (isWindows()) {
                System.load(directory.resolve("dllpath.dll").toString());
                setDllDirectory(directory.toString());
            }
            loaded = true;
        } catch (final Exception error) {
            throw new RuntimeException("Failed to load native libraries", error);
        }
    }

    /**
     * Places dependencies next to the JNI library for the system loader.
     *
     * @param libraries native files on the classpath
     * @return temporary directory containing all libraries
     * @throws IOException if a library cannot be extracted
     */
    private static Path extractLibraries(final List<String> libraries) throws IOException {
        if (libraries.isEmpty()) {
            throw new IllegalStateException("No native libraries found in classpath");
        }
        final Path directory = Files.createTempDirectory("jni_libs_");
        directory.toFile().deleteOnExit();
        for (final String library : libraries) {
            extractToSharedDir(library, directory);
        }
        return directory;
    }

    /**
     * Sets the Windows DLL search directory.
     *
     * <p>
     * Implemented by the supporting native dllpath library and only used on
     * Microsoft Windows.
     * </p>
     *
     * @param path path containing dependent DLLs
     */
    private static native void setDllDirectory(String path);

    /**
     * Determines whether the application is running on Microsoft Windows.
     *
     * @return true if the operating system is Windows, otherwise false
     */
    private static boolean isWindows() {
        return System.getProperty("os.name")
                .toLowerCase()
                .contains("win");
    }

    /**
     * Scans the classpath root for native library files.
     *
     * @return list of native library filenames
     * @throws Exception if the classpath cannot be scanned
     */
    private static List<String> listNativeLibs() throws Exception {
        URL root = NativeLibraryLoader.class.getResource("/");

        if (root == null) {
            return Collections.emptyList();
        }

        Path rootPath = Paths.get(root.toURI());

        try (var stream = Files.list(rootPath)) {
            return stream
                    .map(path -> path.getFileName().toString())
                    .filter(name
                            -> name.endsWith(".dll")
                    || name.endsWith(".so")
                    || name.contains(".so.")
                    || name.endsWith(".dylib"))
                    .collect(Collectors.toList());
        }
    }

    /**
     * Extracts a native library from the classpath into the shared temporary
     * directory.
     *
     * @param filename native library filename
     * @param sharedTempDir directory for the extracted libraries
     * @throws IOException if the library cannot be found or copied
     */
    private static void extractToSharedDir(
            final String filename, final Path sharedTempDir) throws IOException {
        try (InputStream in = NativeLibraryLoader.class.getResourceAsStream("/" + filename)) {
            if (in == null) {
                throw new FileNotFoundException("Native library not found: " + filename);
            }
            final Path out = sharedTempDir.resolve(filename);
            Files.copy(in, out, StandardCopyOption.REPLACE_EXISTING);
            out.toFile().deleteOnExit();
        }
    }
}
