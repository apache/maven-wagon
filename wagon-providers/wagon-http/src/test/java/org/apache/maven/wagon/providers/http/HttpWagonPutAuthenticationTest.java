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

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import com.sun.net.httpserver.HttpServer;
import org.apache.maven.wagon.authentication.AuthenticationInfo;
import org.apache.maven.wagon.repository.Repository;
import org.apache.maven.wagon.shared.http.HttpConfiguration;
import org.apache.maven.wagon.shared.http.HttpMethodConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;

class HttpWagonPutAuthenticationTest {
    private static final byte[] CONTENT = "content".getBytes(StandardCharsets.UTF_8);

    private final List<Boolean> authorized = Collections.synchronizedList(new ArrayList<>());

    private HttpServer server;

    private HttpWagon wagon;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            boolean hasCredentials = exchange.getRequestHeaders().containsKey("Authorization");
            authorized.add(hasCredentials);
            try (InputStream body = exchange.getRequestBody()) {
                byte[] buffer = new byte[1024];
                while (body.read(buffer) >= 0) {
                    // drain
                }
            }
            if (!hasCredentials) {
                exchange.getResponseHeaders().add("WWW-Authenticate", "Basic realm=\"test\"");
            }
            exchange.sendResponseHeaders(hasCredentials ? 201 : 401, -1);
            exchange.close();
        });
        server.start();
        wagon = new HttpWagon();
    }

    @AfterEach
    void stopServer() throws Exception {
        wagon.disconnect();
        server.stop(0);
    }

    private void connect() throws Exception {
        AuthenticationInfo authentication = new AuthenticationInfo();
        authentication.setUserName("user");
        authentication.setPassword("password");
        wagon.connect(
                new Repository("test", "http://127.0.0.1:" + server.getAddress().getPort()), authentication);
    }

    @Test
    void streamedPutSendsCredentialsWithTheFirstRequest() throws Exception {
        connect();

        wagon.putFromStream(new ByteArrayInputStream(CONTENT), "resource", CONTENT.length, -1);

        assertEquals(Collections.singletonList(true), authorized);
    }

    @Test
    void filePutSendsCredentialsWithTheFirstRequest(@TempDir Path directory) throws Exception {
        File file = Files.write(directory.resolve("source"), CONTENT).toFile();
        connect();

        wagon.put(file, "resource");

        assertEquals(Collections.singletonList(true), authorized);
    }

    @Test
    void putWaitsForTheChallengeWhenPreemptiveIsDisabled(@TempDir Path directory) throws Exception {
        File file = Files.write(directory.resolve("source"), CONTENT).toFile();
        HttpConfiguration configuration = new HttpConfiguration();
        configuration.setAll(new HttpMethodConfiguration().setUsePreemptive(false));
        wagon.setHttpConfiguration(configuration);
        connect();

        wagon.put(file, "resource");

        assertEquals(Arrays.asList(false, true), authorized);
    }
}
