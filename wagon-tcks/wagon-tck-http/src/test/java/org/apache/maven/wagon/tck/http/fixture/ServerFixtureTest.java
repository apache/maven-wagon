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

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The part of {@link ServerFixture} which Wagon 3.6 and 4 share.
 */
class ServerFixtureTest {
    private ServerFixture server;

    @BeforeEach
    void start() throws Exception {
        server = new ServerFixture(false);
        server.start();
    }

    @AfterEach
    void stop() throws Exception {
        server.stop();
    }

    @Test
    void sendsFiles() throws Exception {
        assertEquals(200, connect("/base.txt").getResponseCode());
        assertEquals(404, connect("/missing.txt").getResponseCode());
    }

    @Test
    void protectsFiles() throws Exception {
        server.addUser("user", "password");

        assertEquals(401, connect("/protected/base.txt").getResponseCode());
        assertEquals(401, connectAs("user:wrong").getResponseCode());
        assertEquals(200, connectAs("user:password").getResponseCode());
    }

    @Test
    void rejectsOtherMethodsThanGetAndHead() throws Exception {
        HttpURLConnection connection = connect("/base.txt");
        connection.setRequestMethod("DELETE");

        assertEquals(405, connection.getResponseCode());
    }

    @Test
    void readsTheRequestBeforeItRejectsTheMethod() throws Exception {
        int blocks = 512;
        byte[] block = new byte[8192];
        HttpURLConnection connection = connect("/base.txt");
        connection.setRequestMethod("PUT");
        connection.setDoOutput(true);
        connection.setFixedLengthStreamingMode(blocks * block.length);
        try (OutputStream body = connection.getOutputStream()) {
            for (int i = 0; i < blocks; i++) {
                body.write(block);
            }
        }

        assertEquals(405, connection.getResponseCode());
    }

    @Test
    void startsAgain() throws Exception {
        server.addHandler("/path", new ErrorCodeHandler(403, "Forbidden"));
        server.stop();
        server.start();

        assertEquals(200, connect("/base.txt").getResponseCode());
        assertEquals(403, connect("/path").getResponseCode());
    }

    @Test
    void handlerReceivesRequestAndSendsResponse() throws Exception {
        server.addHandler("/path", exchange -> {
            String request = exchange.getRequestMethod() + " " + exchange.getRequestURI() + " in "
                    + exchange.getHttpContext().getPath() + ", "
                    + exchange.getRequestHeaders().getFirst("X-Request") + ", " + read(exchange.getRequestBody());
            byte[] body = request.getBytes(StandardCharsets.US_ASCII);
            exchange.getResponseHeaders().set("X-Response", "sent");
            exchange.sendResponseHeaders(201, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });

        HttpURLConnection connection = connect("/path/below%20it?query=1");
        connection.setRequestMethod("PUT");
        connection.setRequestProperty("X-Request", "received");
        connection.setDoOutput(true);
        connection.getOutputStream().write("content".getBytes(StandardCharsets.US_ASCII));

        assertEquals(201, connection.getResponseCode());
        assertEquals("sent", connection.getHeaderField("X-Response"));
        assertEquals("PUT /path/below%20it?query=1 in /path, received, content", read(connection.getInputStream()));
    }

    @Test
    void handlerServesItsPath() throws Exception {
        server.addHandler("/base.txt", new ErrorCodeHandler(403, "Forbidden"));

        HttpURLConnection connection = connect("/base.txt");

        assertEquals(403, connection.getResponseCode());
        assertEquals("Forbidden", read(connection.getErrorStream()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/path", "/path/"})
    void handlerServesOnlyItsPath(String path) throws Exception {
        server.addHandler(path, new ErrorCodeHandler(403, "Forbidden"));

        assertEquals(403, connect("/path").getResponseCode());
        assertEquals(403, connect("/path/below").getResponseCode());
        assertEquals(404, connect("/path.txt").getResponseCode());
    }

    @Test
    void nestedHandlersServeTheirPaths() throws Exception {
        server.addHandler("/path", new ErrorCodeHandler(403, "Forbidden"));
        server.addHandler("/path/file.jar", new ErrorCodeHandler(410, "Gone"));

        assertEquals(410, connect("/path/file.jar").getResponseCode());
        assertEquals(403, connect("/path/file.jar.sha1").getResponseCode());
    }

    @Test
    void latencyHandlerAnswersHead() throws Exception {
        server.addHandler("/slow", new LatencyHandler(1));
        HttpURLConnection connection = connect("/slow/base.txt");
        connection.setRequestMethod("HEAD");

        assertEquals(200, connection.getResponseCode());
        assertEquals(connect("/base.txt").getContentLength(), connection.getContentLength());
    }

    @Test
    void handlerCannotReplaceAllFiles() {
        assertThrows(
                IllegalArgumentException.class, () -> server.addHandler("/", new ErrorCodeHandler(403, "Forbidden")));
    }

    @Test
    void protectsHandlers() throws Exception {
        server.addUser("user", "password");
        server.addHandler("/protected", new ErrorCodeHandler(403, "Forbidden"));

        assertEquals(401, connect("/protected/base.txt").getResponseCode());
        assertEquals(403, connectAs("user:password").getResponseCode());
        assertEquals(404, connect("/protected.txt").getResponseCode());
    }

    @Test
    void incompleteResponseDropsTheConnection() throws Exception {
        server.addHandler("/incomplete", exchange -> {
            exchange.sendResponseHeaders(200, 100);
            exchange.getResponseBody().write(new byte[] {'a', 'b'});
            exchange.getResponseBody().flush();
            exchange.close();
        });
        HttpURLConnection connection = connect("/incomplete");

        assertEquals(200, connection.getResponseCode());
        assertEquals(100, connection.getContentLength());
        assertEquals("ab", read(connection.getInputStream()));
    }

    @Test
    void handlerCannotSendMoreThanTheAnnouncedLength() throws Exception {
        AtomicBoolean rejected = new AtomicBoolean();
        server.addHandler("/long", exchange -> {
            exchange.sendResponseHeaders(200, 2);
            OutputStream body = exchange.getResponseBody();
            assertThrows(IOException.class, () -> body.write(new byte[4]));
            rejected.set(true);
            exchange.close();
        });

        try {
            read(connect("/long").getInputStream());
        } catch (IOException e) {
            // depends on the version of the JDK
        }
        assertTrue(rejected.get());
    }

    @Test
    void handlerWithoutResponseDropsTheConnection() throws Exception {
        server.addHandler("/dropped", exchange -> exchange.close());

        assertThrows(IOException.class, connect("/dropped")::getResponseCode);
    }

    /**
     * The server of the JDK keeps the client waiting in this case, which is harder to notice before the upgrade.
     */
    @Test
    void handlerHasToCloseTheExchange() throws Exception {
        server.addHandler("/open", exchange -> {
            exchange.sendResponseHeaders(200, 2);
            exchange.getResponseBody().write(new byte[] {'a', 'b'});
        });

        assertEquals("", read(connect("/open").getInputStream()));
    }

    private HttpURLConnection connectAs(String credentials) throws IOException {
        HttpURLConnection connection = connect("/protected/base.txt");
        connection.setRequestProperty(
                "Authorization",
                "Basic " + Base64.getEncoder().encodeToString(credentials.getBytes(StandardCharsets.US_ASCII)));
        return connection;
    }

    private HttpURLConnection connect(String path) throws IOException {
        URL url = new URL("http://" + ServerFixture.SERVER_HOST + ":" + server.getHttpPort() + path);
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setReadTimeout(5000);
        return connection;
    }

    private static String read(InputStream in) throws IOException {
        ByteArrayOutputStream content = new ByteArrayOutputStream();
        int b;
        while ((b = in.read()) > -1) {
            content.write(b);
        }
        return content.toString("US-ASCII");
    }
}
