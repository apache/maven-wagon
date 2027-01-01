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

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;

import org.apache.commons.net.ftp.FTPClient;
import org.apache.ftpserver.FtpServer;
import org.apache.ftpserver.FtpServerFactory;
import org.apache.ftpserver.listener.Listener;
import org.apache.ftpserver.listener.ListenerFactory;
import org.apache.ftpserver.usermanager.PropertiesUserManagerFactory;
import org.apache.ftpserver.usermanager.impl.BaseUser;
import org.apache.ftpserver.usermanager.impl.WritePermission;
import org.apache.maven.wagon.TransferFailedException;
import org.apache.maven.wagon.authentication.AuthenticationInfo;
import org.apache.maven.wagon.proxy.ProxyInfo;
import org.apache.maven.wagon.repository.Repository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FtpWagonLineBreakTest {
    @Test
    void sendsOneCommandForAName(@TempDir Path home) throws Exception {
        Path file = Files.createFile(home.resolve("file"));
        ListenerFactory listenerFactory = new ListenerFactory();
        listenerFactory.setPort(0);
        listenerFactory.setServerAddress("127.0.0.1");
        Listener listener = listenerFactory.createListener();
        FtpServerFactory serverFactory = new FtpServerFactory();
        serverFactory.addListener("default", listener);
        BaseUser user = new BaseUser();
        user.setName("admin");
        user.setPassword("admin");
        user.setAuthorities(Collections.singletonList(new WritePermission()));
        user.setHomeDirectory(home.toString());
        serverFactory.setUserManager(new PropertiesUserManagerFactory().createUserManager());
        serverFactory.getUserManager().save(user);
        FtpServer server = serverFactory.createServer();
        server.start();
        try {
            AuthenticationInfo authentication = new AuthenticationInfo();
            authentication.setUserName("admin");
            authentication.setPassword("admin");
            FtpWagon wagon = new FtpWagon();
            wagon.connect(new Repository("test", "ftp://127.0.0.1:" + listener.getPort()), authentication);

            assertThrows(TransferFailedException.class, () -> wagon.getFileList("dir\r\nfile"));
            assertTrue(wagon.resourceExists("file"));
            wagon.disconnect();
        } finally {
            server.stop();
        }
        assertTrue(Files.exists(file));
    }

    @Test
    void everyClientRejectsALineBreak() {
        ProxyInfo proxy = new ProxyInfo();
        proxy.setHost("localhost");
        FtpHttpWagon proxied = new FtpHttpWagon() {
            @Override
            public ProxyInfo getProxyInfo() {
                return proxy;
            }
        };

        assertRejected(new FtpWagon().createClient());
        assertRejected(new FtpsWagon().createClient());
        assertRejected(proxied.createClient());
    }

    private static void assertRejected(FTPClient client) {
        IOException e = assertThrows(IOException.class, () -> client.sendCommand("CWD", "a\nb"));
        assertEquals("The argument of the FTP command CWD contains a line break", e.getMessage());
    }
}
