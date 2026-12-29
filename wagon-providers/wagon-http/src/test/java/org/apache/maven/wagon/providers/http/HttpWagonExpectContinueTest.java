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

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import org.apache.maven.wagon.authorization.AuthorizationException;
import org.apache.maven.wagon.repository.Repository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * An upload which the server refuses before the client sends the content. The server of the JDK always asks for the
 * content first.
 */
class HttpWagonExpectContinueTest {
    @TempDir
    private File directory;

    private final List<String> headers = new ArrayList<>();

    private final StringBuilder body = new StringBuilder();

    @Test
    void refusedContentIsNotSent() throws Exception {
        File file = new File(directory, "file");
        Files.write(file.toPath(), "content".getBytes(StandardCharsets.US_ASCII));
        HttpWagon wagon = new HttpWagon();
        wagon.setReadTimeout(5000);

        try (ServerSocket server = new ServerSocket(0, 50, InetAddress.getByName("localhost"))) {
            FutureTask<Void> request = new FutureTask<>(() -> refuse(server), null);
            Thread thread = new Thread(request, "expect-continue-server");
            thread.setDaemon(true);
            thread.start();
            wagon.connect(new Repository("test", "http://localhost:" + server.getLocalPort()));

            assertThrows(AuthorizationException.class, () -> wagon.put(file, "file"));
            wagon.disconnect();
            request.get(5, TimeUnit.SECONDS);
        }

        assertTrue(headers.stream().anyMatch("Expect: 100-continue"::equalsIgnoreCase), headers.toString());
        assertEquals("", body.toString());
    }

    private void refuse(ServerSocket server) {
        try (Socket socket = server.accept();
                BufferedReader request =
                        new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII))) {
            String line;
            while ((line = request.readLine()) != null && !line.isEmpty()) {
                headers.add(line);
            }
            socket.getOutputStream()
                    .write("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                            .getBytes(StandardCharsets.US_ASCII));
            readBody(request);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private void readBody(BufferedReader request) {
        try {
            int c;
            while ((c = request.read()) >= 0) {
                body.append((char) c);
            }
        } catch (IOException e) {
            // the client can reset the connection
        }
    }
}
