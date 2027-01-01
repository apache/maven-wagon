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
package org.apache.maven.wagon.providers.ssh.knownhost;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

public class FileKnownHostsProviderTest {
    private File basedir = new File(System.getProperty("basedir", "."));

    private File testKnownHostsFile;

    private FileKnownHostsProvider provider;

    @BeforeEach
    public void setUp() throws Exception {
        File readonlyKnownHostFile = new File(basedir, "src/test/resources/known_hosts");
        testKnownHostsFile = new File(basedir, "target/known_hosts");
        testKnownHostsFile.delete();
        Files.copy(readonlyKnownHostFile.toPath(), testKnownHostsFile.toPath());
        testKnownHostsFile.setLastModified(testKnownHostsFile.lastModified() - 60 * 1000);

        provider = new FileKnownHostsProvider(testKnownHostsFile);
    }

    @Test
    public void testStoreKnownHostsNoChange() throws Exception {
        long timestamp = this.testKnownHostsFile.lastModified();
        // file with the same contents, but with entries swapped
        File sameKnownHostFile = new File(basedir, "src/test/resources/known_hosts_same");
        String contents = new String(Files.readAllBytes(sameKnownHostFile.toPath()), StandardCharsets.US_ASCII);

        provider.storeKnownHosts(contents);
        assertEquals(timestamp, testKnownHostsFile.lastModified(), "known_hosts file is rewritten");
    }

    @Test
    public void testStoreKnownHostsWithChange() throws Exception {
        long timestamp = this.testKnownHostsFile.lastModified();
        File sameKnownHostFile = new File(basedir, "src/test/resources/known_hosts_same");
        String contents = new String(Files.readAllBytes(sameKnownHostFile.toPath()), StandardCharsets.US_ASCII);
        contents += "1 2 3";

        provider.storeKnownHosts(contents);
        assertNotEquals(timestamp, testKnownHostsFile.lastModified(), "known_hosts file is not rewritten");
    }

    @Test
    void startsANewLineForAnAddedHost(@TempDir Path directory) throws Exception {
        Path file = Files.write(directory.resolve("known_hosts"), "a ssh-rsa 1".getBytes(StandardCharsets.US_ASCII));
        KnownHostsProvider hosts = new FileKnownHostsProvider(file.toFile());

        hosts.addKnownHost(new KnownHostEntry("b", "ssh-rsa", "2"));
        hosts.addKnownHost(new KnownHostEntry("c", "ssh-rsa", "3"));

        assertEquals(
                "a ssh-rsa 1\nb ssh-rsa 2\nc ssh-rsa 3\n",
                new String(Files.readAllBytes(file), StandardCharsets.US_ASCII));
    }
}
