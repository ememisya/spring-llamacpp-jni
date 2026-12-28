package com.ememisya.llamacpp.session;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;

/** Binds working-catalog unit tests to the same owner as the test HTTP client. */
public abstract class WorkspaceTest {
    /** Isolated test owner. */
    @BeforeEach
    protected void bindCatalog() {
        Workspace.bind(new Workspace("tester", "Tester"));
    }

    /** Release the thread before another test uses it. */
    @AfterEach
    protected void unbindCatalog() {
        Workspace.bind(null);
    }
}
