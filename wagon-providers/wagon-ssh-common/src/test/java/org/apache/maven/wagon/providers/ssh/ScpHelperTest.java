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
package org.apache.maven.wagon.providers.ssh;

import java.io.File;
import java.io.IOException;
import java.nio.file.FileSystemLoopException;
import java.nio.file.Files;
import java.nio.file.NotDirectoryException;
import java.nio.file.Path;
import java.util.Collections;

import org.apache.maven.wagon.authentication.AuthenticationInfo;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Tests for private key selection and for listing the files of an uploaded directory.
 */
public class ScpHelperTest {

    @AfterEach
    void clearPrivateKeyDirectory() {
        System.clearProperty("wagon.privateKeyDirectory");
    }

    @Test
    void prefersAnyOtherDefaultKeyToEd25519(@TempDir Path home) throws IOException {
        System.setProperty("wagon.privateKeyDirectory", home.toString());
        Path ssh = Files.createDirectory(home.resolve(".ssh"));

        File ed25519 = Files.createFile(ssh.resolve("id_ed25519")).toFile();
        assertEquals(ed25519, ScpHelper.getPrivateKey(new AuthenticationInfo()));

        File rsa = Files.createFile(ssh.resolve("id_rsa")).toFile();
        assertEquals(rsa, ScpHelper.getPrivateKey(new AuthenticationInfo()));

        File ecdsa = Files.createFile(ssh.resolve("id_ecdsa")).toFile();
        assertEquals(ecdsa, ScpHelper.getPrivateKey(new AuthenticationInfo()));
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void followsLinksWhenListingFiles(@TempDir Path temp) throws IOException {
        Path source = Files.createDirectory(temp.resolve("site"));
        Path assets = Files.createDirectory(temp.resolve("assets"));
        Files.createFile(assets.resolve("page"));
        Files.createSymbolicLink(source.resolve("alias"), assets);
        Files.createSymbolicLink(source.resolve("dangling"), temp.resolve("missing"));

        assertEquals(Collections.singletonList("alias/page"), ScpHelper.getFileNames(source.toFile()));

        Files.createSymbolicLink(assets.resolve("back"), source);
        assertThrows(FileSystemLoopException.class, () -> ScpHelper.getFileNames(source.toFile()));
    }

    @Test
    void rejectsASourceThatIsNotADirectory(@TempDir Path temp) throws IOException {
        Path file = Files.createFile(temp.resolve("page"));

        assertThrows(NotDirectoryException.class, () -> ScpHelper.getFileNames(file.toFile()));
    }
}
