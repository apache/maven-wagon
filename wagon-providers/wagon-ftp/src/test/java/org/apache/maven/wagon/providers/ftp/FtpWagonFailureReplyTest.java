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
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;

import org.apache.commons.net.ftp.FTPClient;
import org.apache.commons.net.ftp.FTPFile;
import org.apache.ftpserver.FtpServer;
import org.apache.ftpserver.FtpServerFactory;
import org.apache.ftpserver.listener.Listener;
import org.apache.ftpserver.listener.ListenerFactory;
import org.apache.ftpserver.usermanager.PropertiesUserManagerFactory;
import org.apache.ftpserver.usermanager.impl.BaseUser;
import org.apache.ftpserver.usermanager.impl.WritePermission;
import org.apache.maven.wagon.TransferFailedException;
import org.apache.maven.wagon.authentication.AuthenticationInfo;
import org.apache.maven.wagon.repository.Repository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FtpWagonFailureReplyTest {
    @TempDir
    Path directory;

    private FtpServer server;

    private Listener listener;

    private boolean failListing;

    private boolean abortListing;

    private String[] extraNames = {};

    private final FtpWagon wagon = new FtpWagon() {
        @Override
        protected FTPClient createClient() {
            return new FTPClient() {
                private boolean listingFailed;

                @Override
                public boolean completePendingCommand() throws IOException {
                    super.completePendingCommand();
                    return false;
                }

                @Override
                public FTPFile[] listFiles(String pathname) throws IOException {
                    FTPFile[] files = super.listFiles(pathname);
                    for (String name : extraNames) {
                        FTPFile file = new FTPFile();
                        file.setName(name);
                        file.setType(FTPFile.DIRECTORY_TYPE);
                        files = Arrays.copyOf(files, files.length + 1);
                        files[files.length - 1] = file;
                    }
                    listingFailed = failListing;
                    return listingFailed ? new FTPFile[0] : files;
                }

                @Override
                public int getReplyCode() {
                    if (abortListing) {
                        return 426;
                    }
                    return listingFailed ? 425 : super.getReplyCode();
                }
            };
        }
    };

    @BeforeEach
    void start() throws Exception {
        Path home = Files.createDirectory(directory.resolve("home"));
        Files.write(home.resolve("existing"), "content".getBytes(StandardCharsets.UTF_8));

        ListenerFactory listenerFactory = new ListenerFactory();
        listenerFactory.setPort(0);
        listenerFactory.setServerAddress("127.0.0.1");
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

        AuthenticationInfo authentication = new AuthenticationInfo();
        authentication.setUserName("admin");
        authentication.setPassword("admin");
        wagon.connect(new Repository("test", "ftp://127.0.0.1:" + listener.getPort()), authentication);
    }

    @AfterEach
    void stop() throws Exception {
        wagon.disconnect();
        server.stop();
    }

    @Test
    void skippedFileDownloadLeavesTheControlConnectionUsable() throws Exception {
        File destination = directory.resolve("destination").toFile();
        assertTrue(wagon.resourceExists("existing"));
        assertFalse(wagon.getIfNewer("existing", destination, Long.MAX_VALUE));
        assertFalse(destination.exists());
        assertTrue(wagon.resourceExists("existing"));
    }

    @Test
    void skippedStreamDownloadLeavesTheControlConnectionUsable() throws Exception {
        assertTrue(wagon.resourceExists("existing"));
        assertFalse(wagon.getIfNewerToStream("existing", new ByteArrayOutputStream(), Long.MAX_VALUE));
        assertTrue(wagon.resourceExists("existing"));
    }

    @Test
    void putFailsWhenTheServerRejectsTheTransfer() throws Exception {
        File source = Files.write(directory.resolve("source"), "content".getBytes(StandardCharsets.UTF_8))
                .toFile();

        assertThrows(TransferFailedException.class, () -> wagon.put(source, "uploaded"));
    }

    @Test
    void getFailsWhenTheServerRejectsTheTransfer() {
        File destination = directory.resolve("destination").toFile();

        assertThrows(TransferFailedException.class, () -> wagon.get("existing", destination));
        assertFalse(destination.exists());
    }

    @Test
    void failedListingIsNotAMissingResource() {
        failListing = true;

        assertThrows(
                TransferFailedException.class,
                () -> wagon.get("existing", directory.resolve("destination").toFile()));
    }

    @Test
    void listsOnlyPlainNames() throws Exception {
        extraNames = new String[] {"dir", ".", "..", "../dir", "/dir", "..\\dir"};

        assertEquals(Arrays.asList("existing", "dir/"), wagon.getFileList(""));
    }

    @Test
    void abortedListingIsNotReturnedAsComplete() {
        abortListing = true;

        assertThrows(TransferFailedException.class, () -> wagon.getFileList(""));
    }
}
