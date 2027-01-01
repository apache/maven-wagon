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
import java.util.Collections;

import org.apache.maven.wagon.ResourceDoesNotExistException;
import org.apache.maven.wagon.authentication.AuthenticationInfo;
import org.apache.maven.wagon.providers.ssh.knownhost.NullKnownHostProvider;
import org.apache.maven.wagon.repository.Repository;
import org.apache.sshd.common.file.virtualfs.VirtualFileSystemFactory;
import org.apache.sshd.server.SshServer;
import org.apache.sshd.server.keyprovider.SimpleGeneratorHostKeyProvider;
import org.apache.sshd.sftp.server.SftpSubsystemFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A missing file on a server that words the error "No such file or directory", unlike OpenSSH's "No such file". */
class SftpWagonMissingFileTest {
    private SshServer server;

    private SftpWagon wagon;

    @TempDir
    private Path root;

    @BeforeEach
    void connect() throws Exception {
        Files.createDirectories(root.resolve("repo/dir"));
        Files.write(root.resolve("repo/dir/present.txt"), new byte[] {1});

        server = SshServer.setUpDefaultServer();
        server.setHost("127.0.0.1");
        server.setKeyPairProvider(new SimpleGeneratorHostKeyProvider());
        server.setPasswordAuthenticator((user, password, session) -> true);
        server.setSubsystemFactories(Collections.singletonList(new SftpSubsystemFactory()));
        server.setFileSystemFactory(new VirtualFileSystemFactory(root));
        server.start();

        NullKnownHostProvider knownHosts = new NullKnownHostProvider();
        knownHosts.setHostKeyChecking("no");
        wagon = new SftpWagon();
        wagon.setInteractive(false);
        wagon.setKnownHostsProvider(knownHosts);

        AuthenticationInfo authentication = new AuthenticationInfo();
        authentication.setUserName("user");
        authentication.setPassword("password");
        wagon.connect(new Repository("test", "sftp://127.0.0.1:" + server.getPort() + "/repo"), authentication);
    }

    @AfterEach
    void disconnect() throws Exception {
        try {
            wagon.disconnect();
        } finally {
            server.stop(true);
        }
    }

    @Test
    void getReportsMissingFile() {
        assertThrows(
                ResourceDoesNotExistException.class,
                () -> wagon.get("dir/missing.txt", root.resolve("out").toFile()));
    }

    @Test
    void getReportsMissingParentDirectory() {
        assertThrows(
                ResourceDoesNotExistException.class,
                () -> wagon.get("missing/dir/file.txt", root.resolve("out").toFile()));
    }

    @Test
    void resourceExistsIsFalseForMissingFile() throws Exception {
        assertTrue(wagon.resourceExists("dir/present.txt"));
        assertFalse(wagon.resourceExists("dir/missing.txt"));
    }

    @Test
    void getFileListReportsMissingDirectory() {
        assertThrows(ResourceDoesNotExistException.class, () -> wagon.getFileList("dir/missing"));
    }
}
