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

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.file.FileSystemLoopException;
import java.nio.file.Files;
import java.nio.file.NotDirectoryException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.apache.maven.wagon.CommandExecutionException;
import org.apache.maven.wagon.CommandExecutor;
import org.apache.maven.wagon.Streams;
import org.apache.maven.wagon.TransferFailedException;
import org.apache.maven.wagon.authentication.AuthenticationInfo;
import org.apache.maven.wagon.repository.Repository;
import org.apache.maven.wagon.repository.RepositoryPermissions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for private key selection and for listing the files of an uploaded directory.
 */
public class ScpHelperTest {

    @AfterEach
    void clearPrivateKeyDirectory() {
        System.clearProperty("wagon.privateKeyDirectory");
    }

    @Test
    void prefersRsaThenEcdsaThenEd25519(@TempDir Path home) throws IOException {
        System.setProperty("wagon.privateKeyDirectory", home.toString());
        Path ssh = Files.createDirectory(home.resolve(".ssh"));

        File ed25519 = Files.createFile(ssh.resolve("id_ed25519")).toFile();
        assertEquals(ed25519, ScpHelper.getPrivateKey(new AuthenticationInfo()));

        File ecdsa = Files.createFile(ssh.resolve("id_ecdsa")).toFile();
        assertEquals(ecdsa, ScpHelper.getPrivateKey(new AuthenticationInfo()));

        File rsa = Files.createFile(ssh.resolve("id_rsa")).toFile();
        assertEquals(rsa, ScpHelper.getPrivateKey(new AuthenticationInfo()));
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

    @ParameterizedTest
    @ValueSource(strings = {"/a b", "/$(b)", "/`b`", "/$HOME", "/\"b;c\"", "/a\\b", "/a\\\"b", "/it's", "/a\nb"})
    @DisabledOnOs(OS.WINDOWS)
    void shellReadsAQuotedPathUnchanged(String path) throws Exception {
        Process shell = new ProcessBuilder("/bin/sh", "-c", "printf %s " + ScpHelper.quote(path)).start();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        int read;
        while ((read = shell.getInputStream().read()) >= 0) {
            output.write(read);
        }

        assertEquals(path, output.toString("UTF-8"));
    }

    @Test
    void quotesThePathOfEveryCommand(@TempDir Path source) throws Exception {
        Files.createFile(source.resolve("page"));
        List<String> commands = new ArrayList<>();
        CommandExecutor executor = executor(commands, "");
        ScpHelper helper = new ScpHelper(executor);

        helper.resourceExists("$(b)", executor.getRepository());
        helper.getFileList("$(b)", executor.getRepository());
        helper.createRemoteDirectories("/repo/$(b)", null);
        helper.putDirectory(executor, source.toFile(), "$(b)");

        assertEquals(8, commands.size(), commands::toString);
        for (String command : commands) {
            assertTrue(command.contains("'/repo/$(b)"), command);
        }
    }

    @Test
    void appliesTheDirectoryModeToAnUploadedDirectory(@TempDir Path source) throws Exception {
        Files.createFile(source.resolve("page"));
        List<String> commands = new ArrayList<>();
        CommandExecutor executor = executor(commands, "");

        new ScpHelper(executor).putDirectory(executor, source.toFile(), "dir");

        assertEquals("umask 2; mkdir -p \"/repo/dir\"", commands.get(0));
        assertTrue(commands.get(1).startsWith("umask 2; cd \"/repo/dir\" && unzip "), commands::toString);
        assertTrue(commands.get(2).startsWith("rm -f \"/repo/dir/wagon"), commands::toString);
    }

    @Test
    void extractsWithoutWaitingForAnAnswer(@TempDir Path source) throws Exception {
        Files.createFile(source.resolve("page"));
        List<String> commands = new ArrayList<>();
        CommandExecutor executor = executor(commands, "");

        new ScpHelper(executor).putDirectory(executor, source.toFile(), "dir");

        assertTrue(commands.get(1).endsWith(".zip\" < /dev/null"), commands::toString);
    }

    @Test
    void reportsAFailedExtractionAndRemovesTheArchive(@TempDir Path source) throws Exception {
        Files.createFile(source.resolve("page"));
        List<String> commands = new ArrayList<>();
        CommandExecutionException failure = new CommandExecutionException("Exit code: 9");
        CommandExecutor executor = executor(commands, "", failure);

        TransferFailedException e = assertThrows(
                TransferFailedException.class,
                () -> new ScpHelper(executor).putDirectory(executor, source.toFile(), "dir"));

        assertSame(failure, e.getCause());
        assertEquals(3, commands.size(), commands::toString);
        assertTrue(commands.get(2).startsWith("rm -f \"/repo/dir/wagon"), commands::toString);
    }

    @Test
    void createsAnEmptyDirectoryWithoutAnArchive(@TempDir Path source) throws Exception {
        List<String> commands = new ArrayList<>();
        CommandExecutor executor = executor(commands, "");

        new ScpHelper(executor).putDirectory(executor, source.toFile(), "dir");

        assertEquals(
                Arrays.asList(
                        "umask 2; mkdir -p \"/repo/dir\"",
                        "chgrp -Rf group \"/repo/dir\"",
                        "chmod -Rf 664 \"/repo/dir\""),
                commands);
    }

    @Test
    void listsOnlyPlainNames() throws Exception {
        String line = "-rw-r--r-- 1 user group 1 2006-12-11 09:25 ";
        CommandExecutor executor = executor(
                new ArrayList<>(),
                line + "file\n" + line + "dir/\n" + line + "../file\n" + line + "../\n" + line + "..\n" + line
                        + "/etc/\n" + line + "..\\file\n");

        assertEquals(
                Arrays.asList("file", "dir/"), new ScpHelper(executor).getFileList("dir", executor.getRepository()));
    }

    private static CommandExecutor executor(List<String> commands, String output) {
        return executor(commands, output, null);
    }

    private static CommandExecutor executor(
            List<String> commands, String output, CommandExecutionException extractionFailure) {
        Repository repository = new Repository("test", "scp://host/repo");
        RepositoryPermissions permissions = new RepositoryPermissions();
        permissions.setDirectoryMode("775");
        permissions.setFileMode("664");
        permissions.setGroup("group");
        repository.setPermissions(permissions);
        return (CommandExecutor) Proxy.newProxyInstance(
                ScpHelperTest.class.getClassLoader(), new Class<?>[] {CommandExecutor.class}, (proxy, method, args) -> {
                    if (method.getName().equals("getRepository")) {
                        return repository;
                    }
                    if (method.getName().equals("executeCommand")) {
                        commands.add((String) args[0]);
                        if (extractionFailure != null && ((String) args[0]).contains("unzip")) {
                            throw extractionFailure;
                        }
                    }
                    Streams streams = new Streams();
                    streams.setOut(output);
                    return method.getReturnType() == Streams.class ? streams : null;
                });
    }

    @Test
    void rejectsASourceThatIsNotADirectory(@TempDir Path temp) throws IOException {
        Path file = Files.createFile(temp.resolve("page"));

        assertThrows(NotDirectoryException.class, () -> ScpHelper.getFileNames(file.toFile()));
    }
}
