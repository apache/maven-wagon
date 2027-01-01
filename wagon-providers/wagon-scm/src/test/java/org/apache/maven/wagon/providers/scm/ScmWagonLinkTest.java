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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.apache.maven.scm.manager.BasicScmManager;
import org.apache.maven.wagon.TransferFailedException;
import org.apache.maven.wagon.repository.Repository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Transfers with a repository that contains links.
 */
@DisabledOnOs(OS.WINDOWS)
class ScmWagonLinkTest {
    @TempDir
    Path temp;

    private Path outside;

    private File source;

    private final ScmWagon wagon = new ScmWagon();

    @BeforeEach
    void createRepository() throws Exception {
        outside = Files.createDirectory(temp.resolve("outside"));
        Files.write(outside.resolve("file"), "outside".getBytes(StandardCharsets.UTF_8));
        source = Files.write(temp.resolve("source"), "source".getBytes(StandardCharsets.UTF_8))
                .toFile();
        Path work = Files.createDirectory(temp.resolve("work"));
        Files.createDirectory(work.resolve("dir"));
        Files.write(work.resolve("dir/file"), "inside".getBytes(StandardCharsets.UTF_8));
        Files.createSymbolicLink(work.resolve("link"), outside);
        Files.createSymbolicLink(work.resolve("inside"), work.getFileSystem().getPath("dir"));
        git(work, "init", "-q");
        // the branch that Maven SCM uses by default
        git(work, "symbolic-ref", "HEAD", "refs/heads/master");
        git(work, "add", ".");
        git(
                work,
                "-c",
                "user.name=test",
                "-c",
                "user.email=test@localhost",
                "-c",
                "commit.gpgsign=false",
                "commit",
                "-q",
                "-m",
                "test");
        git(temp, "clone", "-q", "--bare", "work", "repo.git");

        BasicScmManager manager = new BasicScmManager();
        manager.setScmProvider("git", new UserSafeGitExeScmProvider());
        wagon.setScmManager(manager);
        wagon.setCheckoutDirectory(temp.resolve("checkout").toFile());
        wagon.connect(
                new Repository("test", "scm:git:" + temp.resolve("repo.git").toUri()));
    }

    @AfterEach
    void disconnect() throws Exception {
        wagon.disconnect();
    }

    @Test
    void doesNotFollowALinkOutOfTheCheckout() throws Exception {
        Path directory = Files.createDirectories(temp.resolve("directory/link")).getParent();
        Files.write(directory.resolve("link/new"), new byte[] {1});
        File destination = temp.resolve("destination").toFile();

        assertRejected(() -> wagon.get("link/file", destination));
        assertRejected(() -> wagon.put(source, "link/file"));
        assertRejected(() -> wagon.put(source, "link/new"));
        assertRejected(() -> wagon.put(source, "link/sub/new"));
        assertRejected(() -> wagon.putDirectory(directory.toFile(), ""));

        assertFalse(destination.exists());
        assertArrayEquals(new String[] {"file"}, outside.toFile().list());
        assertEquals("outside", new String(Files.readAllBytes(outside.resolve("file")), StandardCharsets.UTF_8));
    }

    @Test
    void followsALinkInsideTheCheckout() throws Exception {
        File destination = temp.resolve("destination").toFile();

        wagon.get("inside/file", destination);

        assertEquals("inside", new String(Files.readAllBytes(destination.toPath()), StandardCharsets.UTF_8));
    }

    private static void assertRejected(Executable transfer) {
        TransferFailedException e = assertThrows(TransferFailedException.class, transfer);
        String reason = e.getCause().getMessage();
        assertTrue(reason.endsWith("is a link to a location outside of the checkout"), reason);
    }

    private static void git(Path directory, String... arguments) throws Exception {
        List<String> command = new ArrayList<>();
        command.add("git");
        command.addAll(Arrays.asList(arguments));
        assertEquals(
                0,
                new ProcessBuilder(command)
                        .directory(directory.toFile())
                        .inheritIO()
                        .start()
                        .waitFor());
    }
}
