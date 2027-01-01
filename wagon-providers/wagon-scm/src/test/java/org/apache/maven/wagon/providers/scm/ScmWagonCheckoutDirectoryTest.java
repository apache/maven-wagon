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
package org.apache.maven.wagon.providers.scm;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ScmWagonCheckoutDirectoryTest {
    private final ScmWagon wagon = new ScmWagon();

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void defaultDirectoryIsPrivate() throws Exception {
        wagon.openConnectionInternal();
        File checkout = wagon.getCheckoutDirectory();

        assertTrue(checkout.isDirectory());
        assertEquals(
                "rwx------",
                PosixFilePermissions.toString(
                        Files.getPosixFilePermissions(checkout.toPath().getParent())));

        wagon.closeConnection();
        assertFalse(checkout.getParentFile().exists());
    }

    @Test
    void createsANewDefaultDirectoryForEachConnection() throws Exception {
        wagon.openConnectionInternal();
        File checkout = wagon.getCheckoutDirectory();
        wagon.closeConnection();
        wagon.openConnectionInternal();

        assertNotEquals(checkout, wagon.getCheckoutDirectory());
        assertTrue(wagon.getCheckoutDirectory().isDirectory());

        wagon.closeConnection();
    }

    @Test
    void keepsTheParentOfAConfiguredDirectory(@TempDir Path parent) throws Exception {
        File checkout = parent.resolve("checkout").toFile();
        wagon.setCheckoutDirectory(checkout);
        wagon.openConnectionInternal();
        assertTrue(checkout.isDirectory());

        wagon.closeConnection();

        assertFalse(checkout.exists());
        assertTrue(Files.exists(parent));
        assertEquals(checkout, wagon.getCheckoutDirectory());
    }
}
