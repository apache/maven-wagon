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

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.file.Path;
import java.util.Collections;

import org.apache.ftpserver.FtpServer;
import org.apache.ftpserver.FtpServerFactory;
import org.apache.ftpserver.listener.Listener;
import org.apache.ftpserver.listener.ListenerFactory;
import org.apache.ftpserver.usermanager.PropertiesUserManagerFactory;
import org.apache.ftpserver.usermanager.impl.BaseUser;
import org.apache.ftpserver.usermanager.impl.WritePermission;
import org.apache.maven.wagon.authentication.AuthenticationInfo;
import org.apache.maven.wagon.observers.Debug;
import org.apache.maven.wagon.repository.Repository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FtpWagonSessionDebugTest {
    @TempDir
    Path home;

    @Test
    void doesNotReportThePassword() throws Exception {
        ListenerFactory listenerFactory = new ListenerFactory();
        listenerFactory.setPort(0);
        listenerFactory.setServerAddress("127.0.0.1");
        Listener listener = listenerFactory.createListener();
        FtpServerFactory serverFactory = new FtpServerFactory();
        serverFactory.addListener("default", listener);
        BaseUser user = new BaseUser();
        user.setName("admin");
        user.setPassword("not-for-logs");
        user.setAuthorities(Collections.singletonList(new WritePermission()));
        user.setHomeDirectory(home.toString());
        serverFactory.setUserManager(new PropertiesUserManagerFactory().createUserManager());
        serverFactory.getUserManager().save(user);
        FtpServer server = serverFactory.createServer();
        server.start();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try {
            AuthenticationInfo authentication = new AuthenticationInfo();
            authentication.setUserName("admin");
            authentication.setPassword("not-for-logs");
            FtpWagon wagon = new FtpWagon();
            wagon.addSessionListener(new Debug(new PrintStream(output, true)));
            wagon.connect(new Repository("test", "ftp://127.0.0.1:" + listener.getPort()), authentication);
            wagon.disconnect();
        } finally {
            server.stop();
        }

        String messages = output.toString("UTF-8");
        assertTrue(messages.contains("USER admin"), messages);
        assertTrue(messages.contains("PASS"), messages);
        assertFalse(messages.contains("not-for-logs"), messages);
    }
}
