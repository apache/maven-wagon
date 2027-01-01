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
package org.apache.maven.wagon.providers.ftp;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;

import org.apache.ftpserver.FtpServer;
import org.apache.ftpserver.FtpServerFactory;
import org.apache.ftpserver.listener.Listener;
import org.apache.ftpserver.listener.ListenerFactory;
import org.apache.ftpserver.ssl.SslConfigurationFactory;
import org.apache.ftpserver.usermanager.PropertiesUserManagerFactory;
import org.apache.ftpserver.usermanager.impl.BaseUser;
import org.apache.ftpserver.usermanager.impl.WritePermission;
import org.apache.maven.wagon.authentication.AuthenticationException;
import org.apache.maven.wagon.authentication.AuthenticationInfo;
import org.apache.maven.wagon.repository.Repository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The server uses a self-signed certificate for localhost that is valid until 2126.
 */
class FtpsWagonCertificateTest {
    private static final String TRUST_STORE = "javax.net.ssl.trustStore";

    @TempDir
    Path home;

    private final String previousTrustStore = System.getProperty(TRUST_STORE);

    private Path keyStore;

    private FtpServer server;

    private Listener listener;

    @BeforeEach
    void start() throws Exception {
        keyStore = Paths.get(getClass().getResource("/ssl/keystore").toURI());
        Files.createFile(home.resolve("existing"));

        SslConfigurationFactory ssl = new SslConfigurationFactory();
        ssl.setKeystoreFile(keyStore.toFile());
        ssl.setKeystorePassword("wagonhttp");
        ListenerFactory listenerFactory = new ListenerFactory();
        listenerFactory.setPort(0);
        listenerFactory.setServerAddress("127.0.0.1");
        listenerFactory.setSslConfiguration(ssl.createSslConfiguration());
        listener = listenerFactory.createListener();
        FtpServerFactory serverFactory = new FtpServerFactory();
        serverFactory.addListener("default", listener);
        BaseUser user = new BaseUser();
        user.setName("admin");
        user.setPassword("admin");
        user.setAuthorities(Collections.singletonList(new WritePermission()));
        user.setHomeDirectory(home.toString());
        serverFactory.setUserManager(new PropertiesUserManagerFactory().createUserManager());
        serverFactory.getUserManager().save(user);
        server = serverFactory.createServer();
        server.start();
    }

    @AfterEach
    void stop() {
        if (previousTrustStore == null) {
            System.clearProperty(TRUST_STORE);
        } else {
            System.setProperty(TRUST_STORE, previousTrustStore);
        }
        server.stop();
    }

    @Test
    void rejectsACertificateOfAnUnknownIssuer() {
        assertThrows(AuthenticationException.class, this::connect);
    }

    @Test
    void acceptsACertificateFromTheTrustStoreOfTheJvm() throws Exception {
        System.setProperty(TRUST_STORE, keyStore.toString());

        FtpsWagon wagon = connect();

        assertTrue(wagon.resourceExists("existing"));
        wagon.disconnect();
    }

    private FtpsWagon connect() throws Exception {
        AuthenticationInfo authentication = new AuthenticationInfo();
        authentication.setUserName("admin");
        authentication.setPassword("admin");
        FtpsWagon wagon = new FtpsWagon();
        wagon.connect(new Repository("test", "ftps://localhost:" + listener.getPort()), authentication);
        return wagon;
    }
}
