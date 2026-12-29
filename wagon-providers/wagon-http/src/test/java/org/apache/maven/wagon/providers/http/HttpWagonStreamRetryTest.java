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
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import com.sun.net.httpserver.HttpExchange;
import org.apache.maven.wagon.TransferFailedException;
import org.apache.maven.wagon.events.TransferEvent;
import org.apache.maven.wagon.events.TransferListener;
import org.apache.maven.wagon.repository.Repository;
import org.apache.maven.wagon.shared.http.HttpConfiguration;
import org.apache.maven.wagon.shared.http.HttpMethodConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * Uploads of a stream which the server refuses once with 429 after it read the body.
 */
class HttpWagonStreamRetryTest extends HttpWagonHttpServerTestCase {
    private static final String CONTENT = "content";

    private boolean refused;

    private final List<String> bodies = Collections.synchronizedList(new ArrayList<>());

    private final TransferListener listener = mock(TransferListener.class);

    private final HttpWagon wagon = new HttpWagon() {
        @Override
        protected int backoff(int wait, String url) {
            return wait;
        }
    };

    @BeforeEach
    void connect() throws Exception {
        startServer(this::refuseOnce);
        wagon.setReadTimeout(5000);
        wagon.addTransferListener(listener);
        wagon.connect(new Repository("test", "http://localhost:" + getPort()));
    }

    @AfterEach
    void disconnect() throws Exception {
        wagon.disconnect();
        stopServer();
    }

    @Test
    void streamIsSentAgainByDefault() throws Exception {
        assertSentAgain();
    }

    @Test
    void streamIsSentAgainWithExpectContinue() throws Exception {
        setExpectContinue("%b,true");

        assertSentAgain();
    }

    private void assertSentAgain() throws Exception {
        wagon.putFromStream(content(), "resource");

        assertEquals(Arrays.asList(CONTENT, CONTENT), bodies);
        verify(listener).transferCompleted(any(TransferEvent.class));
    }

    @Test
    void readStreamOfUnknownLengthIsNotSentAgain() {
        setExpectContinue("%b,false");

        assertRefused(assertThrows(TransferFailedException.class, () -> wagon.putFromStream(content(), "resource")));
    }

    @Test
    void readStreamOfKnownLengthIsNotSentAgain() {
        setExpectContinue("%b,false");

        assertRefused(assertThrows(
                TransferFailedException.class, () -> wagon.putFromStream(content(), "resource", CONTENT.length(), 0)));
    }

    private void assertRefused(TransferFailedException exception) {
        assertTrue(exception.getMessage().contains("429"), exception.getMessage());
        assertEquals(Collections.singletonList(CONTENT), bodies);
        verify(listener).transferError(any(TransferEvent.class));
        verify(listener, never()).transferCompleted(any(TransferEvent.class));
    }

    private static InputStream content() {
        return new ByteArrayInputStream(CONTENT.getBytes(StandardCharsets.US_ASCII));
    }

    private void setExpectContinue(String value) {
        HttpMethodConfiguration parameters = new HttpMethodConfiguration();
        parameters.addParam("http.protocol.expect-continue", value);
        HttpConfiguration configuration = new HttpConfiguration();
        configuration.setAll(parameters);
        wagon.setHttpConfiguration(configuration);
    }

    private synchronized void refuseOnce(HttpExchange exchange) throws IOException {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        int b;
        while ((b = exchange.getRequestBody().read()) >= 0) {
            body.write(b);
        }
        bodies.add(body.toString("US-ASCII"));
        respond(exchange, refused ? HttpURLConnection.HTTP_CREATED : 429);
        refused = true;
    }
}
