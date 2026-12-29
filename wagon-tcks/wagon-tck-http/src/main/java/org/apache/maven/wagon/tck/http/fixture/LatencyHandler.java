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
package org.apache.maven.wagon.tck.http.fixture;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URISyntaxException;
import java.nio.file.Files;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static org.apache.maven.wagon.tck.http.util.TestUtil.getResource;

/**
 * Sends a file of the server root slowly, or never answers.
 *
 * @since 3.6.0
 */
public class LatencyHandler implements HttpHandler {
    private static final Logger LOGGER = LoggerFactory.getLogger(LatencyHandler.class);

    private static final int BUFFER_SIZE = 32;

    private final int latencyMs;

    /**
     * @param latencyMs the delay before each block of 32 bytes. If it is negative, no response is sent and the handler
     *            waits until it is notified.
     */
    public LatencyHandler(final int latencyMs) {
        this.latencyMs = latencyMs;
    }

    @Override
    public void handle(final HttpExchange exchange) throws IOException {
        try {
            if (latencyMs < 0) {
                LOGGER.info("Starting infinite wait.");
                synchronized (this) {
                    wait();
                }
            } else {
                sendSlowly(exchange);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            exchange.close();
        }
    }

    private void sendSlowly(final HttpExchange exchange) throws IOException, InterruptedException {
        // the path of this handler is not a part of the path of the file
        String path = exchange.getRequestURI()
                .getPath()
                .substring(exchange.getHttpContext().getPath().length());
        File file;
        try {
            file = getResource(ServerFixture.SERVER_ROOT_RESOURCE_PATH + path);
        } catch (URISyntaxException e) {
            throw new IOException("Cannot find " + path, e);
        }

        LOGGER.info(
                "Sending {} bytes, with a delay of {} ms for every {} bytes", file.length(), latencyMs, BUFFER_SIZE);
        if ("HEAD".equals(exchange.getRequestMethod())) {
            Thread.sleep(latencyMs);
            exchange.getResponseHeaders().set("Content-Length", Long.toString(file.length()));
            // the server of Java 8 can drop a persistent connection after a response without a body
            exchange.getResponseHeaders().set("Connection", "close");
            exchange.sendResponseHeaders(200, -1);
            return;
        }
        exchange.sendResponseHeaders(200, file.length());
        try (InputStream in = Files.newInputStream(file.toPath())) {
            OutputStream out = exchange.getResponseBody();
            byte[] buffer = new byte[BUFFER_SIZE];
            int read;
            while ((read = in.read(buffer)) > -1) {
                Thread.sleep(latencyMs);
                out.write(buffer, 0, read);
            }
        }
    }
}
