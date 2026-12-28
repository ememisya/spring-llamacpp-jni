package com.ememisya.llamacpp.session;

import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.web.context.request.SessionScope;

/** MVC slices mock the backend and only need the servlet cache lifecycle. */
@TestConfiguration
public class MockWorkspaceScope {
    /** @return scoped proxy support for isolated controller tests */
    @Bean
    static BeanFactoryPostProcessor servletScope() {
        return factory -> factory.registerScope("workspace", new SessionScope());
    }
}
