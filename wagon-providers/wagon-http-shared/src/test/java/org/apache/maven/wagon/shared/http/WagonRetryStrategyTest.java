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
package org.apache.maven.wagon.shared.http;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.Collection;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpServer;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.classic.methods.HttpPost;
import org.apache.hc.client5.http.classic.methods.HttpPut;
import org.apache.hc.client5.http.classic.methods.HttpUriRequestBase;
import org.apache.hc.client5.http.impl.ChainElement;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClientBuilder;
import org.apache.hc.client5.http.impl.classic.HttpRequestRetryExec;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.HttpEntity;
import org.apache.hc.core5.http.io.entity.ByteArrayEntity;
import org.apache.hc.core5.http.io.entity.HttpEntityWrapper;
import org.apache.hc.core5.http.io.entity.InputStreamEntity;
import org.apache.hc.core5.util.TimeValue;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class WagonRetryStrategyTest {

    /** Closes the connection without a response. */
    private static final int DROP = 0;

    private static final int RETRIES = 2;

    private static final byte[] CONTENT = {1, 2, 3};

    private final AtomicInteger requests = new AtomicInteger();

    private volatile int status;

    private HttpServer server;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            byte[] buffer = new byte[256];
            while (exchange.getRequestBody().read(buffer) >= 0) {
                // the request is complete
            }
            if (status != DROP) {
                exchange.getResponseHeaders().add("Connection", "close");
                exchange.sendResponseHeaders(status, -1);
            }
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void noStatusIsRetriedUnlessConfigured() throws Exception {
        assertEquals(1, requestsFor(503, Collections.emptyList(), new HttpGet(uri())));
        assertEquals(1, requestsFor(429, Collections.emptyList(), new HttpGet(uri())));
    }

    @Test
    void defaultStatusesAreOnly503() throws Exception {
        assertEquals(1 + RETRIES, requestsFor(503, WagonStatusRetryStrategy.DEFAULT_STATUSES, new HttpGet(uri())));
        assertEquals(1, requestsFor(429, WagonStatusRetryStrategy.DEFAULT_STATUSES, new HttpGet(uri())));
    }

    @Test
    void uploadIsRetriedOnlyIfItsBodyCanBeSentAgain() throws Exception {
        assertEquals(1 + RETRIES, requestsFor(503, WagonStatusRetryStrategy.DEFAULT_STATUSES, put(repeatable())));
        assertEquals(
                1,
                requestsFor(
                        503,
                        WagonStatusRetryStrategy.DEFAULT_STATUSES,
                        put(new InputStreamEntity(
                                new ByteArrayInputStream(CONTENT), ContentType.APPLICATION_OCTET_STREAM))));
    }

    @Test
    void sentRequestIsRepeatedOnlyIfItIsIdempotent() throws Exception {
        status = DROP;
        try (CloseableHttpClient client = client(Collections.emptyList())) {
            assertThrows(IOException.class, () -> client.execute(put(repeatable()), response -> null));
            assertEquals(1 + RETRIES, requests.getAndSet(0));

            HttpPost post = new HttpPost(uri());
            post.setEntity(repeatable());
            assertThrows(IOException.class, () -> client.execute(post, response -> null));
            assertEquals(1, requests.get());
        }
    }

    @Test
    void incompleteRequestIsRepeatedEvenIfItIsNotIdempotent() throws Exception {
        status = 201;
        AtomicInteger writes = new AtomicInteger();
        HttpPost post = new HttpPost(uri());
        post.setEntity(new HttpEntityWrapper(repeatable()) {
            @Override
            public void writeTo(OutputStream output) throws IOException {
                if (writes.incrementAndGet() <= RETRIES) {
                    throw new IOException("connection reset");
                }
                super.writeTo(output);
            }
        });
        try (CloseableHttpClient client = client(Collections.emptyList())) {
            int code = client.execute(post, response -> response.getCode());

            assertEquals(201, code);
            assertEquals(1 + RETRIES, writes.get());
        }
    }

    private static HttpEntity repeatable() {
        return new ByteArrayEntity(CONTENT, ContentType.APPLICATION_OCTET_STREAM);
    }

    private HttpPut put(HttpEntity entity) {
        HttpPut put = new HttpPut(uri());
        put.setEntity(entity);
        return put;
    }

    private String uri() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/";
    }

    private int requestsFor(int responseStatus, Collection<Integer> statuses, HttpUriRequestBase request)
            throws IOException {
        requests.set(0);
        status = responseStatus;
        try (CloseableHttpClient client = client(statuses)) {
            int code = client.execute(request, response -> response.getCode());
            assertEquals(responseStatus, code);
        }
        return requests.get();
    }

    private static CloseableHttpClient client(Collection<Integer> statuses) {
        return HttpClientBuilder.create()
                .setRequestExecutor(new WagonRequestExecutor())
                .setRetryStrategy(
                        new WagonRetryStrategy(RETRIES, WagonRetryStrategy.NON_RETRYABLE_EXCEPTIONS, true, false))
                .addExecInterceptorBefore(
                        ChainElement.RETRY.name(),
                        "STATUS_RETRY",
                        new HttpRequestRetryExec(
                                new WagonStatusRetryStrategy(statuses, RETRIES, TimeValue.ofMilliseconds(1))))
                .build();
    }
}
