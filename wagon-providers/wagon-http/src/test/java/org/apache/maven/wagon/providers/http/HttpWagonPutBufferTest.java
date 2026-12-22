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
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.sun.net.httpserver.HttpServer;
import org.apache.maven.wagon.TransferFailedException;
import org.apache.maven.wagon.repository.Repository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class HttpWagonPutBufferTest {
    private static final byte[] CONTENT = "content".getBytes(StandardCharsets.UTF_8);

    private HttpServer server;

    private HttpWagon wagon;

    private volatile int status = 201;

    @BeforeEach
    void startServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (InputStream body = exchange.getRequestBody()) {
                byte[] buffer = new byte[1024];
                while (body.read(buffer) >= 0) {
                    // drain
                }
            }
            exchange.sendResponseHeaders(status, -1);
            exchange.close();
        });
        server.start();
        wagon = new HttpWagon();
        wagon.connect(
                new Repository("test", "http://127.0.0.1:" + server.getAddress().getPort()));
    }

    @AfterEach
    void stopServer() throws Exception {
        wagon.disconnect();
        server.stop(0);
    }

    private static Set<Path> buffers() throws IOException {
        // the JDK may have read java.io.tmpdir before surefire set it, so ask where temporary files really go
        Path probe = Files.createTempFile("probe", ".tmp");
        Files.delete(probe);
        try (Stream<Path> files = Files.list(probe.getParent())) {
            return files.filter(file -> file.getFileName().toString().startsWith("wagon-http-put-"))
                    .collect(Collectors.toSet());
        }
    }

    @Test
    void bufferIsDeletedAfterAnUpload() throws Exception {
        Set<Path> before = buffers();

        wagon.putFromStream(new ByteArrayInputStream(CONTENT), "resource", CONTENT.length, -1);

        assertEquals(before, buffers());
    }

    @Test
    void bufferIsDeletedAfterAFailedUpload() throws Exception {
        Set<Path> before = buffers();
        status = 500;

        assertThrows(
                TransferFailedException.class,
                () -> wagon.putFromStream(new ByteArrayInputStream(CONTENT), "resource", CONTENT.length, -1));

        assertEquals(before, buffers());
    }

    @Test
    void bufferIsDeletedWhenTheSourceCannotBeRead() throws Exception {
        Set<Path> before = buffers();
        InputStream source = new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("read failed");
            }
        };

        assertThrows(TransferFailedException.class, () -> wagon.putFromStream(source, "resource", 1, -1));

        assertEquals(before, buffers());
    }
}
