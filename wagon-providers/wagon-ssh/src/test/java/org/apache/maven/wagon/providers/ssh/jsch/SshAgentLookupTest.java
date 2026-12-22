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
package org.apache.maven.wagon.providers.ssh.jsch;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import org.apache.maven.wagon.WagonException;
import org.apache.maven.wagon.authentication.AuthenticationInfo;
import org.apache.maven.wagon.repository.Repository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SshAgentLookupTest {
    @Test
    @DisabledOnOs(OS.WINDOWS)
    void connectingDoesNotCreateTheWindowsPipeAsAFile() throws Exception {
        Path pipe = Paths.get("\\\\.\\pipe\\openssh-ssh-agent");
        Files.deleteIfExists(pipe);
        AuthenticationInfo authentication = new AuthenticationInfo();
        authentication.setUserName("user");
        authentication.setPassword("password");
        ScpWagon wagon = new ScpWagon();

        // nothing listens on port 1, the agent is looked up before the connection is made
        assertThrows(
                WagonException.class,
                () -> wagon.connect(new Repository("test", "scp://127.0.0.1:1/tmp"), authentication));

        assertFalse(Files.exists(pipe));
    }
}
