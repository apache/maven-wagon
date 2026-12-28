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

import java.io.InputStream;

import org.codehaus.plexus.testing.PlexusExtension;

/** Resource helpers inherited from PlexusTestCase in Wagon 3.5.3. */
abstract class LegacyTestResources {
    /** @deprecated Use {@link PlexusExtension#getTestConfiguration(Class)}. */
    @Deprecated
    public static String getTestConfiguration(Class<?> testClass) {
        return PlexusExtension.getTestConfiguration(testClass);
    }

    /** @deprecated Use {@link PlexusExtension#getTestConfiguration(Class)}. */
    @Deprecated
    public String getTestConfiguration() {
        return getTestConfiguration(getClass());
    }

    /** @deprecated Load the test resource directly. */
    @Deprecated
    protected InputStream getConfiguration() throws Exception {
        return getConfiguration(null);
    }

    /** @deprecated Load the test resource directly. */
    @Deprecated
    protected InputStream getConfiguration(String name) throws Exception {
        return getResourceAsStream(getConfigurationName(name));
    }

    /** @deprecated Supply the resource name explicitly. */
    @Deprecated
    protected String getCustomConfigurationName() {
        return null;
    }

    /** @deprecated Supply the resource name explicitly. */
    @Deprecated
    protected String getConfigurationName(String name) {
        return getClass().getName().replace('.', '/') + ".xml";
    }

    /** @deprecated Use {@link Class#getResourceAsStream(String)}. */
    @Deprecated
    protected InputStream getResourceAsStream(String name) {
        return getClass().getResourceAsStream(name);
    }

    /** @deprecated Use {@link Class#getClassLoader()}. */
    @Deprecated
    protected ClassLoader getClassLoader() {
        return getClass().getClassLoader();
    }
}
