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
import java.net.Authenticator;
import java.net.Authenticator.RequestorType;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.PasswordAuthentication;
import java.net.URL;
import java.util.Base64;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CopyOnWriteArrayList;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.apache.maven.wagon.ConnectionException;
import org.apache.maven.wagon.TransferFailedException;
import org.apache.maven.wagon.authentication.AuthenticationInfo;
import org.apache.maven.wagon.proxy.ProxyInfo;
import org.apache.maven.wagon.repository.Repository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Two servers on different ports, so that they are two origins.
 */
class LightweightHttpWagonOriginTest {
    private final List<String> firstHeaders = new CopyOnWriteArrayList<>();

    private final List<String> secondHeaders = new CopyOnWriteArrayList<>();

    private volatile String userAgent;

    private HttpServer first;

    private HttpServer second;

    @BeforeEach
    void startServers() throws IOException {
        second = start(secondHeaders, null);
        first = start(firstHeaders, url(second));
    }

    @AfterEach
    void stopServers() {
        first.stop(0);
        second.stop(0);
    }

    @Test
    void usesTheCredentialsOfTheWagonThatTransfers() throws Exception {
        LightweightHttpWagon firstWagon = connect(first, "first");
        LightweightHttpWagon secondWagon = connect(second, "second");

        firstWagon.getToStream("protected", new ByteArrayOutputStream());
        assertTrue(secondWagon.resourceExists("protected"));
        secondWagon.disconnect();
        assertTrue(firstWagon.resourceExists("protected"));
        firstWagon.disconnect();

        assertEquals(basic("first"), firstHeaders.get(1));
        assertFalse(firstHeaders.contains(basic("second")), firstHeaders::toString);
        assertEquals(basic("second"), secondHeaders.get(1));
        assertFalse(secondHeaders.contains(basic("first")), secondHeaders::toString);
    }

    @Test
    void providesTheCredentialsOfTheRepository() throws Exception {
        LightweightHttpWagon wagon = connect(first, "first");

        PasswordAuthentication answer = requestAuthentication(url(first));
        assertEquals("first", answer.getUserName());
        assertNull(requestAuthentication(url(second)));

        wagon.disconnect();
    }

    private static PasswordAuthentication requestAuthentication(String url) throws Exception {
        URL target = new URL(url);
        return Authenticator.requestPasswordAuthentication(
                target.getHost(), null, target.getPort(), "http", "test", "Basic", target, RequestorType.SERVER);
    }

    @ParameterizedTest
    @ValueSource(ints = {300, 301, 302, 303, 307, 308})
    void scopesHeadersToTheOrigin(int status) throws Exception {
        LightweightHttpWagon wagon = connect(first, "first");
        wagon.setPreemptiveAuthentication(true);
        Properties headers = new Properties();
        headers.setProperty("X-Token", "token");
        wagon.setHttpHeaders(headers);

        wagon.getToStream(status + "/other/file", new ByteArrayOutputStream());
        assertTrue(wagon.resourceExists(status + "/other/file"));
        wagon.disconnect();

        assertEquals(basic("first") + " token", firstHeaders.get(0));
        assertEquals("null", secondHeaders.get(0));
        assertEquals("null", secondHeaders.get(1));
    }

    @Test
    void keepsTheUserAgentForAnotherOrigin() throws Exception {
        LightweightHttpWagon wagon = connect(first, "first");
        Properties headers = new Properties();
        headers.setProperty("User-Agent", "agent");
        wagon.setHttpHeaders(headers);

        wagon.getToStream("302/other/file", new ByteArrayOutputStream());
        wagon.disconnect();

        assertEquals("agent", userAgent);
    }

    @Test
    void sendsAllHeadersIfConfigured() throws Exception {
        LightweightHttpWagon wagon = connect(first, "first");
        wagon.setPreemptiveAuthentication(true);
        Properties headers = new Properties();
        headers.setProperty("X-Token", "token");
        wagon.setHttpHeaders(headers);

        System.setProperty("maven.wagon.http.originScopedHeaders", "false");
        try {
            wagon.getToStream("302/other/file", new ByteArrayOutputStream());
        } finally {
            System.clearProperty("maven.wagon.http.originScopedHeaders");
        }
        wagon.disconnect();

        assertEquals("null token", secondHeaders.get(0));
    }

    @Test
    void failsForARedirectItCannotFollow() throws Exception {
        LightweightHttpWagon wagon = connect(first, "first");

        for (String resource : new String[] {"302/none/file", "305/other/file", "302/ftp/file"}) {
            assertThrows(
                    TransferFailedException.class,
                    () -> wagon.getToStream(resource, new ByteArrayOutputStream()),
                    resource);
            assertThrows(TransferFailedException.class, () -> wagon.resourceExists(resource), resource);
        }
        wagon.disconnect();
    }

    @Test
    void hasNoCredentialsAfterDisconnect() throws Exception {
        LightweightHttpWagon wagon = connect(first, "first");
        wagon.getToStream("file", new ByteArrayOutputStream());
        Thread other = new Thread(() -> {
            try {
                wagon.disconnect();
            } catch (ConnectionException e) {
                throw new IllegalStateException(e);
            }
        });
        other.start();
        other.join();

        HttpURLConnection connection = (HttpURLConnection) new URL(url(first) + "/protected").openConnection();

        assertEquals(401, connection.getResponseCode());
        assertFalse(firstHeaders.contains(basic("first")), firstHeaders::toString);
    }

    @Test
    void usesTheCredentialsOfASocksProxy() throws Exception {
        ProxyInfo proxy = new ProxyInfo();
        proxy.setType(ProxyInfo.PROXY_SOCKS5);
        proxy.setHost("127.0.0.1");
        proxy.setPort(1080);
        proxy.setUserName("proxy");
        proxy.setPassword("proxy-secret");
        AuthenticationInfo authentication = new AuthenticationInfo();
        authentication.setUserName("first");
        authentication.setPassword("secret");
        LightweightHttpWagon wagon = new LightweightHttpWagon();
        wagon.connect(new Repository("test", url(first)), authentication, protocol -> proxy);

        // the call the JDK makes for a SOCKS 5 proxy
        PasswordAuthentication answer = Authenticator.requestPasswordAuthentication(
                "127.0.0.1", null, 1080, "SOCKS5", "SOCKS authentication", null);
        wagon.disconnect();

        assertEquals("proxy", answer.getUserName());
        assertEquals("proxy-secret", new String(answer.getPassword()));
    }

    @Test
    void keepsHeadersWithinTheOrigin() throws Exception {
        LightweightHttpWagon wagon = connect(first, "first");
        Properties headers = new Properties();
        headers.setProperty("X-Token", "token");
        wagon.setHttpHeaders(headers);

        wagon.getToStream("302/same/file", new ByteArrayOutputStream());
        wagon.disconnect();

        assertEquals("null token", firstHeaders.get(1));
    }

    @Test
    void failsAfterTooManyRedirects() throws Exception {
        LightweightHttpWagon wagon = connect(first, "first");

        assertThrows(TransferFailedException.class, () -> wagon.getToStream("loop", new ByteArrayOutputStream()));
        assertThrows(TransferFailedException.class, () -> wagon.resourceExists("loop"));
        wagon.disconnect();
    }

    @ParameterizedTest
    @CsvSource({
        "http://host, http://host/file, true",
        "http://host, http://HOST:80/file, true",
        "http://host, https://host/file, true",
        "http://host, https://host:8443/file, false",
        "http://host, http://host:8080/file, false",
        "http://host, https://other/file, false",
        "http://host:8080, https://host/file, false",
        "https://host, http://host/file, false"
    })
    void allowsAuthenticationForTheRepositoryAndItsTlsPort(String repository, String url, boolean allowed)
            throws Exception {
        LightweightHttpWagon wagon = new LightweightHttpWagon();
        wagon.connect(new Repository("test", repository));

        assertEquals(allowed, wagon.isAuthenticationAllowed(new URL(url)));

        wagon.disconnect();
    }

    private HttpServer start(List<String> headers, String other) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().toString();
            String authorization = exchange.getRequestHeaders().getFirst("Authorization");
            userAgent = exchange.getRequestHeaders().getFirst("User-Agent");
            String token = exchange.getRequestHeaders().getFirst("X-Token");
            headers.add(authorization + (token == null ? "" : " " + token));
            if (path.startsWith("/loop")) {
                redirect(exchange, 302, path + "x");
            } else if (path.startsWith("/30")) {
                // "/<status>/<target>/<path>": the other server, this server, another protocol or no location
                String[] parts = path.split("/", 4);
                int status = Integer.parseInt(parts[1]);
                switch (parts[2]) {
                    case "other":
                        redirect(exchange, status, other + "/" + parts[3]);
                        break;
                    case "ftp":
                        redirect(exchange, status, "ftp://127.0.0.1/" + parts[3]);
                        break;
                    case "same":
                        redirect(exchange, status, "/" + parts[3]);
                        break;
                    default:
                        respond(exchange, status);
                }
            } else if (path.equals("/protected") && authorization == null) {
                exchange.getResponseHeaders().set("WWW-Authenticate", "Basic realm=\"test\"");
                respond(exchange, 401);
            } else {
                respond(exchange, 200);
            }
        });
        server.start();
        return server;
    }

    private static void redirect(HttpExchange exchange, int status, String location) throws IOException {
        exchange.getResponseHeaders().set("Location", location);
        respond(exchange, status);
    }

    private static void respond(HttpExchange exchange, int status) throws IOException {
        // the server of JDK 8 can drop a connection that is used again after a response without a body
        exchange.getResponseHeaders().set("Connection", "close");
        exchange.sendResponseHeaders(status, -1);
        exchange.close();
    }

    private static String url(HttpServer server) {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private static String basic(String user) {
        return "Basic " + Base64.getEncoder().encodeToString((user + ":secret").getBytes());
    }

    private static LightweightHttpWagon connect(HttpServer server, String user) throws Exception {
        AuthenticationInfo authentication = new AuthenticationInfo();
        authentication.setUserName(user);
        authentication.setPassword("secret");
        LightweightHttpWagon wagon = new LightweightHttpWagon();
        wagon.connect(new Repository("test", url(server)), authentication);
        return wagon;
    }
}
