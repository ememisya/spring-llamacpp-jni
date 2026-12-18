package com.ememisya.llamacpp;

import java.io.FileNotFoundException;
import java.lang.reflect.InvocationTargetException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Tests the application classpath loader in isolation from the JNI validation suite. */
class NativeLibraryLoaderTest {

    /** @throws Exception if the extracted library fails to load */
    @Test
    void loadsClasspathLibrariesOnce() throws Exception {
        assumeTrue(NativeLibraryLoader.class.getResource("/" + System.mapLibraryName("llama_jni")) != null);
        final URL location = NativeLibraryLoader.class.getProtectionDomain().getCodeSource().getLocation();
        try (var loader = new URLClassLoader(new URL[] {location}, ClassLoader.getPlatformClassLoader())) {
            final var load = loader.loadClass(NativeLibraryLoader.class.getName()).getMethod("loadAll");
            assertDoesNotThrow(() -> load.invoke(null));
            assertDoesNotThrow(() -> load.invoke(null));
        }
    }

    /**
     * An empty directory cannot provide a native backend.
     *
     * @param directory classpath without native resources
     * @throws Exception if the isolated classpath cannot be created
     */
    @Test
    void reportsMissingPackagedLibraries(@TempDir final Path directory) throws Exception {
        final var error = assertInstanceOf(IllegalStateException.class, loadFailure(directory.toUri().toURL()));
        assertEquals("No native libraries found in classpath", error.getMessage());
    }

    /**
     * Class loaders without a listable root must report a packaging error.
     *
     * @throws Exception if the isolated loader cannot be created
     */
    @Test
    void handlesUnavailableClasspathRoot() throws Exception {
        assertEquals("No native libraries found in classpath", loadFailure(null).getMessage());
    }

    /**
     * A library found while scanning the directory may be missing when extraction starts.
     *
     * @param name platform-specific library name
     * @param directory directory used only for discovery
     * @throws Exception if the fixture cannot be created
     */
    @ParameterizedTest
    @ValueSource(strings = {"missing.dll", "missing.dylib", "missing.so", "missing.so.1"})
    void reportsDisappearingDependency(final String name, @TempDir final Path directory) throws Exception {
        Files.createFile(directory.resolve(name));
        final var error = assertInstanceOf(FileNotFoundException.class, loadFailure(directory.toUri().toURL()));
        assertEquals("Native library not found: " + name, error.getMessage());
    }

    /**
     * Supplies a directory listing independently of the resources available to the class loader.
     *
     * @param root directory to scan, or null if the classpath has no root
     * @return underlying extraction error
     * @throws Exception if the fixture class cannot be loaded
     */
    private static Throwable loadFailure(final URL root) throws Exception {
        final URL classes = NativeLibraryLoader.class.getProtectionDomain().getCodeSource().getLocation();
        try (var loader = new URLClassLoader(new URL[] {classes}, ClassLoader.getPlatformClassLoader()) {
            /** Redirects discovery while preserving normal resource lookups. */
            @Override
            public URL getResource(final String name) {
                return name.isEmpty() ? root : super.getResource(name);
            }
        }) {
            final var load = loader.loadClass(NativeLibraryLoader.class.getName()).getMethod("loadAll");
            final var failure = assertThrows(InvocationTargetException.class, () -> load.invoke(null));
            return failure.getCause().getCause();
        }
    }
}
