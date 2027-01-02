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

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import com.sun.net.httpserver.HttpServer;
import org.apache.http.HttpException;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.HttpPut;
import org.apache.http.client.methods.HttpUriRequest;
import org.apache.maven.wagon.observers.ChecksumObserver;
import org.apache.maven.wagon.repository.Repository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;

class HttpWagonReplayTest {
    @Test
    void checksumCoversOnlyTheLastAttempt(@TempDir Path temp) throws Exception {
        Path source = Files.write(temp.resolve("source"), "sample".getBytes(StandardCharsets.US_ASCII));
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try {
                while (exchange.getRequestBody().read() != -1) {
                    // Consume the whole upload before replying.
                }
                exchange.sendResponseHeaders(201, -1);
            } finally {
                exchange.close();
            }
        });
        HttpWagon wagon = new HttpWagon() {
            @Override
            protected CloseableHttpResponse execute(HttpUriRequest request) throws HttpException, IOException {
                // Simulate HttpClient consuming the body once before retrying the same request.
                ((HttpPut) request).getEntity().writeTo(new ByteArrayOutputStream());
                return super.execute(request);
            }
        };
        ChecksumObserver observer = new ChecksumObserver();
        wagon.addTransferListener(observer);
        server.start();
        try {
            wagon.connect(new Repository(
                    "test", "http://127.0.0.1:" + server.getAddress().getPort()));
            wagon.put(source.toFile(), "upload");
            assertEquals("5e8ff9bf55ba3508199d22e984129be6", observer.getActualChecksum());
        } finally {
            server.stop(0);
            wagon.disconnect();
        }
    }
}
