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

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import com.jcraft.jsch.IdentityRepository;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.KeyPair;
import org.apache.maven.wagon.authentication.AuthenticationException;
import org.apache.maven.wagon.authentication.AuthenticationInfo;
import org.apache.maven.wagon.providers.ssh.knownhost.NullKnownHostProvider;
import org.apache.maven.wagon.repository.Repository;
import org.apache.sshd.common.config.keys.PublicKeyEntry;
import org.apache.sshd.server.SshServer;
import org.apache.sshd.server.keyprovider.SimpleGeneratorHostKeyProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Which keys are offered to a server, and in which order, when an agent and a default key file are both present. */
class SshKeyOrderTest {
    private static final String KEY_DIRECTORY = "wagon.privateKeyDirectory";

    private final List<String> offered = new CopyOnWriteArrayList<>();

    private final JSch agent = new JSch();

    private String previousKeyDirectory;

    private SshServer server;

    private String accepted;

    @TempDir
    private Path home;

    @BeforeEach
    void startServer() throws IOException {
        previousKeyDirectory = System.getProperty(KEY_DIRECTORY);
        System.setProperty(KEY_DIRECTORY, home.toString());
        Files.createDirectory(home.resolve(".ssh"));

        server = SshServer.setUpDefaultServer();
        server.setHost("127.0.0.1");
        server.setKeyPairProvider(new SimpleGeneratorHostKeyProvider());
        server.setPublickeyAuthenticator((user, key, session) -> {
            String fingerprint = PublicKeyEntry.toString(key);
            if (!offered.contains(fingerprint)) {
                offered.add(fingerprint);
            }
            return fingerprint.equals(accepted);
        });
        server.start();
    }

    @AfterEach
    void stopServer() throws IOException {
        server.stop(true);
        if (previousKeyDirectory == null) {
            System.clearProperty(KEY_DIRECTORY);
        } else {
            System.setProperty(KEY_DIRECTORY, previousKeyDirectory);
        }
    }

    @Test
    void defaultKeyFileIsTriedAfterTheKeysOfTheAgent() throws Exception {
        String agentKey = addToAgent(newKey());
        accepted = writeKey(newKey(), "id_rsa");

        assertDoesNotThrow(() -> connect(null));

        assertEquals(Arrays.asList(agentKey, accepted), offered);
        assertEquals(1, agent.getIdentityRepository().getIdentities().size(), "the agent was changed");
    }

    @Test
    void agentIsTriedBeforeTheDefaultKeyFile() throws Exception {
        accepted = addToAgent(newKey());
        writeKey(newKey(), "id_rsa");

        assertDoesNotThrow(() -> connect(null));

        assertEquals(Collections.singletonList(accepted), offered);
    }

    @Test
    void unusableDefaultKeyFileDoesNotDisableTheAgent() throws Exception {
        accepted = addToAgent(newKey());
        Files.write(home.resolve(".ssh/id_rsa"), "not a key".getBytes());

        assertDoesNotThrow(() -> connect(null));
    }

    @Test
    void configuredKeyIsTheOnlyOneOffered() throws Exception {
        accepted = addToAgent(newKey());
        String configured = writeKey(newKey(), "configured");

        assertThrows(AuthenticationException.class, () -> connect(home.resolve(".ssh/configured")));

        assertEquals(Collections.singletonList(configured), offered);
    }

    private void connect(Path privateKey) throws Exception {
        ScpWagon wagon = new ScpWagon() {
            @Override
            IdentityRepository agentIdentityRepository() {
                return agent.getIdentityRepository();
            }
        };
        wagon.setInteractive(false);
        wagon.setStrictHostKeyChecking("no");
        wagon.setKnownHostsProvider(new NullKnownHostProvider());
        AuthenticationInfo authentication = new AuthenticationInfo();
        authentication.setUserName("user");
        if (privateKey != null) {
            authentication.setPrivateKey(privateKey.toString());
        }
        wagon.connect(new Repository("test", "scp://127.0.0.1:" + server.getPort() + "/tmp"), authentication);
        wagon.disconnect();
    }

    private static KeyPair newKey() throws Exception {
        return KeyPair.genKeyPair(new JSch(), KeyPair.RSA, 2048);
    }

    private String addToAgent(KeyPair key) throws Exception {
        ByteArrayOutputStream pem = new ByteArrayOutputStream();
        key.writePrivateKey(pem);
        agent.addIdentity("agent", pem.toByteArray(), null, null);
        return publicKey(key);
    }

    private String writeKey(KeyPair key, String name) throws Exception {
        key.writePrivateKey(home.resolve(".ssh").resolve(name).toString());
        return publicKey(key);
    }

    private static String publicKey(KeyPair key) throws Exception {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        key.writePublicKey(line, "");
        return PublicKeyEntry.toString(
                PublicKeyEntry.parsePublicKeyEntry(line.toString("US-ASCII").trim())
                        .resolvePublicKey(null, Collections.emptyMap(), null));
    }
}
