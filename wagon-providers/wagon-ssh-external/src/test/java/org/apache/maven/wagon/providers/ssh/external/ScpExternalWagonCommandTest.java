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
package org.apache.maven.wagon.providers.ssh.external;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.apache.maven.wagon.authentication.AuthenticationException;
import org.apache.maven.wagon.authentication.AuthenticationInfo;
import org.apache.maven.wagon.repository.Repository;
import org.apache.maven.wagon.resource.Resource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ScpExternalWagonCommandTest {
    private final ScpExternalWagon wagon = new ScpExternalWagon();

    @ParameterizedTest
    @CsvSource({
        "org/a-1.0+b_2.jar, org/a-1.0+b_2.jar",
        "a b, a\\ b",
        "a;b, a\\;b",
        "$(b), \\$\\(b\\)",
        "`b`, \\`b\\`",
        "caf\u00e9, caf\u00e9"
    })
    void escapesTheRemotePath(String name, String escaped) throws Exception {
        wagon.connect(new Repository("test", "scpexe://host/repo"), authentication("user"));

        List<String> command = wagon.buildCommandLine(new Resource(name), new File("target/file"), false)
                .command();

        assertEquals("user@host:/repo/" + escaped, command.get(command.size() - 2));
    }

    /**
     * Uses stand-ins for ssh and for both kinds of scp: one gives the target to a shell, the other takes it literally.
     */
    @ParameterizedTest
    @CsvSource({
        "literal, file(1).jar",
        "shell, file(1).jar",
        "literal, a b",
        "shell, a b",
        "literal, $(b)",
        "shell, $(b)",
        "literal, plain.jar",
        "shell, plain.jar"
    })
    @DisabledOnOs(OS.WINDOWS)
    void uploadsToTheExactName(String scp, String name, @TempDir Path temp) throws Exception {
        Path home = Files.createDirectory(temp.resolve("home"));
        Path repository = temp.resolve("C# $x");
        Path source = Files.write(temp.resolve("source"), new byte[] {1, 2});
        String last = "for last; do :; done; ";
        wagon.setSshExecutable(script(temp.resolve("ssh"), last + "cd '" + home + "' && exec /bin/sh -c \"$last\""));
        String target = "source=$PWD/source; " + last + "target=${last#*:}; cd '" + home + "' && ";
        wagon.setScpExecutable(script(
                temp.resolve("scp"),
                target
                        + (scp.equals("shell")
                                ? "eval \"cat > $target\" < \"$source\""
                                : "cat \"$source\" > \"$target\"")));
        Repository remote = new Repository("test", "scpexe://host/repo");
        remote.setBasedir(repository.toString());
        wagon.connect(remote, authentication("user"));

        wagon.put(source.toFile(), "dir/" + name);

        assertArrayEquals(
                new byte[] {1, 2}, Files.readAllBytes(repository.resolve("dir").resolve(name)));
        assertEquals(1, repository.resolve("dir").toFile().list().length);
        assertEquals(0, home.toFile().list().length);
    }

    private static String script(Path file, String commands) throws IOException {
        Files.write(file, ("#!/bin/sh\n" + commands + "\n").getBytes(StandardCharsets.UTF_8));
        assertTrue(file.toFile().setExecutable(true));
        return file.toString();
    }

    @Test
    void rejectsAHostThatIsAnOption() {
        assertThrows(
                AuthenticationException.class,
                () -> wagon.connect(new Repository("test", "scpexe://-name/repo"), authentication(null)));
        assertThrows(
                AuthenticationException.class,
                () -> wagon.connect(new Repository("test", "scpexe://host/repo"), authentication("-name")));
    }

    private static AuthenticationInfo authentication(String user) {
        AuthenticationInfo authentication = new AuthenticationInfo();
        authentication.setUserName(user);
        authentication.setPassword("secret");
        return authentication;
    }
}
