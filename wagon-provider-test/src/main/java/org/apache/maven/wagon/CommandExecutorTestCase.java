/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package org.apache.maven.wagon;

import javax.inject.Inject;

import java.io.File;
import java.lang.reflect.Method;

import org.apache.maven.wagon.authentication.AuthenticationInfo;
import org.apache.maven.wagon.repository.Repository;
import org.codehaus.plexus.ContainerConfiguration;
import org.codehaus.plexus.PlexusConstants;
import org.codehaus.plexus.PlexusContainer;
import org.codehaus.plexus.testing.PlexusExtension;
import org.codehaus.plexus.testing.PlexusTest;
import org.codehaus.plexus.testing.PlexusTestConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Base class for command executor tests.
 *
 * @author <a href="mailto:brett@apache.org">Brett Porter</a>
 *
 */
@PlexusTest
public abstract class CommandExecutorTestCase extends LegacyTestResources implements PlexusTestConfiguration {

    @Inject
    private PlexusContainer container;

    private String testName;

    @BeforeEach
    void captureCommandTestName(TestInfo info) {
        testName = info.getTestMethod().map(Method::getName).orElseGet(info::getDisplayName);
    }

    /** @deprecated Use Jupiter's {@link TestInfo}. */
    @Deprecated
    public String getName() {
        return testName;
    }

    /** @deprecated Use {@link PlexusExtension#getBasedir()}. */
    @Deprecated
    public static String getBasedir() {
        return PlexusExtension.getBasedir();
    }

    /** @deprecated Use {@link PlexusExtension#getTestFile(String)}. */
    @Deprecated
    public static File getTestFile(String path) {
        return PlexusExtension.getTestFile(path);
    }

    /** @deprecated Use {@link PlexusExtension#getTestPath(String)}. */
    @Deprecated
    public static String getTestPath(String path) {
        return PlexusExtension.getTestPath(path);
    }

    /** @deprecated Jupiter supplies the name through {@link TestInfo}. */
    @Deprecated
    public void setName(String name) {
        testName = name;
    }

    /** @deprecated Use {@link PlexusExtension#getTestFile(String, String)}. */
    @Deprecated
    public static File getTestFile(String basedir, String path) {
        return PlexusExtension.getTestFile(basedir, path);
    }

    /** @deprecated Use {@link PlexusExtension#getTestPath(String, String)}. */
    @Deprecated
    public static String getTestPath(String basedir, String path) {
        return PlexusExtension.getTestPath(basedir, path);
    }

    /** @deprecated Inject the container or the required component directly. */
    @Deprecated
    protected PlexusContainer getContainer() {
        return container;
    }

    /** @deprecated Inject the required component directly. */
    @Deprecated
    protected <T> T lookup(Class<T> role) throws Exception {
        return getContainer().lookup(role);
    }

    /** @deprecated Inject the required component directly. */
    @Deprecated
    protected <T> T lookup(Class<T> role, String hint) throws Exception {
        return getContainer().lookup(role, hint);
    }

    /** @deprecated Use a typed lookup on the injected container. */
    @Deprecated
    @SuppressWarnings("unchecked")
    protected <T> T lookup(String role) throws Exception {
        return (T) getContainer().lookup(role);
    }

    /** @deprecated Use a typed lookup on the injected container. */
    @Deprecated
    @SuppressWarnings("unchecked")
    protected <T> T lookup(String role, String hint) throws Exception {
        return (T) getContainer().lookup(role, hint);
    }

    /** @deprecated Release the component through the injected container. */
    @Deprecated
    protected void release(Object component) throws Exception {
        getContainer().release(component);
    }

    @Override
    public void customizeConfiguration(ContainerConfiguration configuration) {
        // the providers are @Named beans now, so the container has to read META-INF/sisu
        configuration.setClassPathScanning(PlexusConstants.SCANNING_INDEX);
    }

    @Test
    public void testErrorInCommandExecuted() throws Exception {
        CommandExecutor exec = container.lookup(CommandExecutor.class);

        Repository repository = getTestRepository();

        AuthenticationInfo authenticationInfo = new AuthenticationInfo();
        authenticationInfo.setUserName(System.getProperty("user.name"));

        exec.connect(repository, authenticationInfo);

        try {
            exec.executeCommand("fail");
            fail("Command should have failed");
        } catch (CommandExecutionException e) {
            assertTrue(e.getMessage().trim().endsWith("fail: command not found"));
        } finally {
            exec.disconnect();
        }
    }

    @Test
    public void testIgnoreFailuresInCommandExecuted() throws Exception {
        CommandExecutor exec = container.lookup(CommandExecutor.class);

        Repository repository = getTestRepository();

        AuthenticationInfo authenticationInfo = new AuthenticationInfo();
        authenticationInfo.setUserName(System.getProperty("user.name"));

        exec.connect(repository, authenticationInfo);

        try {
            Streams streams = exec.executeCommand("fail", true);
            // expect no exception, and stderr has something.
            assertTrue(streams.getErr().length() > 0);
        } finally {
            exec.disconnect();
        }
    }

    @Test
    public void testExecuteSuccessfulCommand() throws Exception {
        CommandExecutor exec = container.lookup(CommandExecutor.class);

        Repository repository = getTestRepository();

        AuthenticationInfo authenticationInfo = new AuthenticationInfo();
        authenticationInfo.setUserName(System.getProperty("user.name"));

        exec.connect(repository, authenticationInfo);

        try {
            exec.executeCommand("ls");
        } finally {
            exec.disconnect();
        }
    }

    protected abstract Repository getTestRepository();
}
