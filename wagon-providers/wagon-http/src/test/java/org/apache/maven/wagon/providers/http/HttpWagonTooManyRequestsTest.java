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

import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;

import org.apache.maven.wagon.events.TransferEvent;
import org.apache.maven.wagon.events.TransferListener;
import org.apache.maven.wagon.repository.Repository;
import org.eclipse.jetty.servlet.ServletHolder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * Transfers which the server refuses with 429 before it accepts them.
 */
class HttpWagonTooManyRequestsTest extends HttpWagonHttpServerTestCase {
    private static final int REFUSALS = 4;

    private static final byte[] CONTENT = "content".getBytes(StandardCharsets.US_ASCII);

    private final AtomicInteger requests = new AtomicInteger();

    private final TransferListener listener = mock(TransferListener.class);

    private final AtomicInteger backoffs = new AtomicInteger();

    private final HttpWagon wagon = new HttpWagon() {
        @Override
        protected int backoff(int wait, String url) {
            backoffs.incrementAndGet();
            return wait;
        }
    };

    @TempDir
    private Path temp;

    @BeforeEach
    void connect() throws Exception {
        context.addServlet(new ServletHolder(new RefusingServlet()), "/*");
        startServer();
        wagon.addTransferListener(listener);
        wagon.connect(new Repository("test", "http://localhost:" + getPort()));
    }

    @AfterEach
    void disconnect() throws Exception {
        wagon.disconnect();
        stopServer();
    }

    @Test
    void downloadReturnsTheContentOfTheRetry() throws Exception {
        Path file = Files.write(temp.resolve("file"), new byte[] {1, 2, 3});

        wagon.get("resource", file.toFile());

        assertArrayEquals(CONTENT, Files.readAllBytes(file));
        assertCompletedOnce();
    }

    @Test
    void uploadIsCompletedOnce() throws Exception {
        wagon.put(Files.write(temp.resolve("file"), CONTENT).toFile(), "resource");

        assertCompletedOnce();
    }

    private void assertCompletedOnce() {
        assertEquals(REFUSALS + 1, requests.get());
        // HttpClient does not repeat a request on its own, without a delay
        assertEquals(REFUSALS, backoffs.get());
        verify(listener).transferCompleted(any(TransferEvent.class));
        verify(listener, never()).transferError(any(TransferEvent.class));
    }

    private class RefusingServlet extends HttpServlet {
        @Override
        protected void service(HttpServletRequest request, HttpServletResponse response) throws IOException {
            if (requests.getAndIncrement() < REFUSALS) {
                response.setStatus(429);
            } else {
                response.getOutputStream().write(CONTENT);
            }
        }
    }
}
