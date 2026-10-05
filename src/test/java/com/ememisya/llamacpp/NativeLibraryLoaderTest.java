package com.ememisya.llamacpp;

import java.lang.reflect.InvocationTargetException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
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
     * @param directory classpath without native resources
     * @throws Exception if the isolated classpath cannot be created
     */
    @Test
    void reportsMissingPackagedLibraries(@TempDir final Path directory) throws Exception {
        final String classFile = NativeLibraryLoader.class.getName().replace('.', '/') + ".class";
        final Path target = directory.resolve(classFile);
        Files.createDirectories(target.getParent());
        try (var bytes = NativeLibraryLoader.class.getResourceAsStream("/" + classFile)) {
            Files.copy(bytes, target);
        }
        try (var loader = new URLClassLoader(new URL[] {directory.toUri().toURL()}, ClassLoader.getPlatformClassLoader())) {
            final var load = loader.loadClass(NativeLibraryLoader.class.getName()).getMethod("loadAll");
            final var failure = assertThrows(InvocationTargetException.class, () -> load.invoke(null));
            assertEquals("No native libraries found in classpath", failure.getCause().getCause().getMessage());
        }
    }
}
