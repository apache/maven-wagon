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
package org.apache.maven.wagon.providers.http;

import javax.net.ssl.SSLException;

import java.io.File;
import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.SocketTimeoutException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import org.apache.maven.wagon.TransferFailedException;
import org.apache.maven.wagon.Wagon;
import org.apache.maven.wagon.repository.Repository;
import org.apache.maven.wagon.shared.http.HttpConfiguration;
import org.apache.maven.wagon.shared.http.HttpMethodConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * User: jdumay Date: 24/01/2008 Time: 17:17:34
 */
public class HttpWagonTimeoutTest extends HttpWagonHttpServerTestCase {
    @TempDir
    Path tempDir;

    @BeforeEach
    protected void setUp() throws Exception {
        startServer(exchange -> {
            try {
                Thread.sleep(2000);
            } catch (InterruptedException e) {
                // the server is stopped
            }
            respond(exchange, HttpURLConnection.HTTP_OK);
        });
    }

    @Test
    public void testGetTimeout() throws Exception {
        Exception thrown = null;

        try {
            Wagon wagon = getWagon();
            wagon.setReadTimeout(1000);

            Repository testRepository = new Repository();
            testRepository.setUrl("http://localhost:" + getPort());

            wagon.connect(testRepository);

            File destFile = tempDir.resolve(getName()).toFile();

            wagon.get("timeoutfile", destFile);

            wagon.disconnect();
        } catch (Exception e) {
            thrown = e;
        } finally {
            stopServer();
        }

        assertNotNull(thrown);
        assertEquals(TransferFailedException.class, thrown.getClass());
        assertInstanceOf(SocketTimeoutException.class, thrown.getCause());
    }

    @Test
    public void testResourceExits() throws Exception {
        Exception thrown = null;

        try {
            Wagon wagon = getWagon();
            wagon.setReadTimeout(1000);

            Repository testRepository = new Repository();
            testRepository.setUrl("http://localhost:" + getPort());

            wagon.connect(testRepository);

            wagon.resourceExists("timeoutfile");

            wagon.disconnect();
        } catch (Exception e) {
            thrown = e;
        } finally {
            stopServer();
        }

        assertNotNull(thrown);
        assertEquals(TransferFailedException.class, thrown.getClass());
        assertInstanceOf(SocketTimeoutException.class, thrown.getCause());
    }

    @Test
    public void testPutTimeout() throws Exception {
        Exception thrown = null;

        try {
            Wagon wagon = getWagon();
            wagon.setReadTimeout(1000);

            Repository testRepository = new Repository();
            testRepository.setUrl("http://localhost:" + getPort());

            wagon.connect(testRepository);

            File destFile = Files.createFile(tempDir.resolve("Hello.tmp")).toFile();

            wagon.put(destFile, "timeoutfile");

            wagon.disconnect();
        } catch (Exception e) {
            thrown = e;
        } finally {
            stopServer();
        }

        assertNotNull(thrown);
        assertEquals(TransferFailedException.class, thrown.getClass());
        assertInstanceOf(SocketTimeoutException.class, thrown.getCause());
    }

    @Test
    public void testConnectionTimeout() throws Exception {
        // the system accepts the connection, but nothing answers the TLS handshake, which the connection timeout covers
        try (ServerSocket silentServer = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))) {
            HttpWagon wagon = (HttpWagon) getWagon();
            wagon.setHttpConfiguration(
                    new HttpConfiguration().setAll(new HttpMethodConfiguration().setConnectionTimeout(500)));

            wagon.connect(new Repository("test", "https://127.0.0.1:" + silentServer.getLocalPort()));

            // well below the default connection timeout of 60 seconds
            TransferFailedException thrown = assertTimeoutPreemptively(
                    Duration.ofSeconds(30),
                    () -> assertThrows(TransferFailedException.class, () -> wagon.resourceExists("/foobar")));

            // a timeout, not a refused connection; JDK 8 before 8u512 wraps the timeout in an SSLException
            Throwable cause = thrown.getCause();
            assertInstanceOf(InterruptedIOException.class, cause instanceof SSLException ? cause.getCause() : cause);

            wagon.disconnect();
        } finally {
            stopServer();
        }
    }
}
