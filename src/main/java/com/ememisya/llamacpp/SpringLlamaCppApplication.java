package com.ememisya.llamacpp;

import com.ememisya.llamacpp.worker.InferenceWorker;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Entry point for the Spring Boot application integrating the llama.cpp native
 * backend with a REST API and supporting infrastructure.
 *
 * <p>
 * This class bootstraps the Spring context, performs component scanning, and
 * starts the embedded server.</p>
 */
@SpringBootApplication
public class SpringLlamaCppApplication {

    /**
     * Launches the Spring Boot application.
     *
     * @param args command-line arguments passed to the application
     */
    public static void main(final String[] args) {
        if (args.length == 1 && "--jni-worker".equals(args[0])) {
            InferenceWorker.run();
            return;
        }
        SpringApplication.run(SpringLlamaCppApplication.class, args);
    }
}
