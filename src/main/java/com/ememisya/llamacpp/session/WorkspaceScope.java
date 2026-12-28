package com.ememisya.llamacpp.session;

import org.springframework.beans.factory.ObjectFactory;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.config.Scope;
import org.springframework.stereotype.Component;

/** A transferable HTTP session scope that also works on inference threads. */
@Component
public final class WorkspaceScope implements Scope, BeanFactoryPostProcessor {

    @Override
    public void postProcessBeanFactory(final ConfigurableListableBeanFactory factory) {
        factory.registerScope("workspace", this);
    }

    @Override
    public Object get(final String name, final ObjectFactory<?> factory) {
        return Workspace.current().get(name, factory);
    }

    @Override
    public Object remove(final String name) {
        return Workspace.current().remove(name);
    }

    @Override
    public void registerDestructionCallback(final String name, final Runnable callback) {
        Workspace.current().register(name, callback);
    }

    @Override
    public Object resolveContextualObject(final String key) {
        return null;
    }

    @Override
    public String getConversationId() {
        return Workspace.current().id.toString();
    }
}
