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

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

import org.apache.maven.wagon.authentication.AuthenticationInfo;
import org.apache.maven.wagon.repository.Repository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Uses a stand-in for the programs of PuTTY, which records its arguments and the password file.
 */
@DisabledOnOs(OS.WINDOWS)
class ScpExternalWagonPasswordTest {
    private static final String PASSWORD = "s\u00e9cret pass";

    private final ScpExternalWagon wagon = new ScpExternalWagon();

    @TempDir
    private Path temp;

    @Test
    void plinkReadsThePasswordFromAFile() throws Exception {
        wagon.setSshExecutable(program("plink"));
        connect(PASSWORD);

        wagon.executeCommand(temp.resolve("command").toString());

        assertPasswordFile();
    }

    @Test
    void pscpReadsThePasswordFromAFile() throws Exception {
        wagon.setScpExecutable(program("pscp"));
        connect(PASSWORD);

        wagon.get("file", temp.resolve("file").toFile());

        assertPasswordFile();
    }

    @Test
    void emptyPasswordIsNotPassed() throws Exception {
        wagon.setSshExecutable(program("plink"));
        connect("");

        wagon.executeCommand(temp.resolve("command").toString());

        assertFalse(Files.readAllLines(temp.resolve("arguments")).contains("-pwfile"));
    }

    private void connect(String password) throws Exception {
        AuthenticationInfo authentication = new AuthenticationInfo();
        authentication.setUserName("user");
        authentication.setPassword(password);
        wagon.connect(new Repository("test", "scpexe://host/repo"), authentication);
    }

    private String program(String name) throws Exception {
        Path program = temp.resolve(name);
        String script = "#!/bin/sh\ncd '" + temp + "'\nprintf '%s\\n' \"$@\" > arguments\n"
                + "while [ $# -gt 1 ]; do\n"
                + "  if [ \"$1\" = -pwfile ]; then cat \"$2\" > password; ls -l \"$2\" > mode; fi\n"
                + "  shift\ndone\ntouch \"$1\"\n";
        Files.write(program, script.getBytes(StandardCharsets.UTF_8));
        assertTrue(program.toFile().setExecutable(true));
        return program.toString();
    }

    private void assertPasswordFile() throws Exception {
        List<String> arguments = Files.readAllLines(temp.resolve("arguments"));
        assertFalse(arguments.contains("-pw"), arguments::toString);
        assertFalse(arguments.contains(PASSWORD), arguments::toString);
        assertEquals(PASSWORD, new String(Files.readAllBytes(temp.resolve("password")), StandardCharsets.UTF_8));
        String mode = new String(Files.readAllBytes(temp.resolve("mode")), StandardCharsets.UTF_8);
        assertTrue(mode.startsWith("-rw-------"), mode);
        Path file = Paths.get(arguments.get(arguments.indexOf("-pwfile") + 1));
        assertTrue(file.isAbsolute());
        assertFalse(Files.exists(file));
    }
}
