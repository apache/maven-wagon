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
import java.net.InetSocketAddress;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.apache.hc.client5.http.auth.AuthScope;
import org.apache.maven.wagon.authentication.AuthenticationInfo;
import org.apache.maven.wagon.proxy.ProxyInfo;
import org.apache.maven.wagon.repository.Repository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The server acts as a proxy, so that the repository can use the default port.
 */
class HttpWagonRepositoryCredentialsTest {
    private HttpServer server;

    private final List<String> requests = new CopyOnWriteArrayList<>();

    @BeforeEach
    void startProxy() throws Exception {
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", exchange -> {
            String authorization = exchange.getRequestHeaders().getFirst("Authorization");
            String uri = exchange.getRequestURI().toString();
            requests.add(uri + " " + authorization);
            if (authorization == null) {
                exchange.getResponseHeaders().set("WWW-Authenticate", "Basic realm=\"test\"");
                respond(exchange, 401);
            } else {
                respond(exchange, 200);
            }
        });
        server.start();
    }

    @AfterEach
    void stopProxy() {
        server.stop(0);
    }

    @Test
    void answersTheChallengeOfTheRepository() throws Exception {
        get("file");

        assertEquals(2, requests.size(), requests::toString);
        assertTrue(requests.get(1).contains("Basic "), requests::toString);
    }

    @ParameterizedTest
    @CsvSource({
        "http://host, 80, true",
        "http://host, 443, true",
        "http://host, 8081, false",
        "https://host, 443, true",
        "https://host, 8443, false",
        "http://host:8081, 8081, true"
    })
    void usesTheCredentialsForTheDefaultPort(String url, int port, boolean expected) throws Exception {
        CredentialsWagon wagon = new CredentialsWagon();
        wagon.connect(new Repository("test", url), authentication());

        assertEquals(expected, wagon.hasCredentials(port));

        wagon.disconnect();
    }

    @Test
    void sendsCredentialsWithTheFirstRequestOfAnUpload() throws Exception {
        HttpWagon wagon = connect();
        try {
            wagon.putFromStream(new ByteArrayInputStream(new byte[] {1}), "file", 1, -1);
        } finally {
            wagon.disconnect();
        }

        assertEquals(1, requests.size(), requests::toString);
        assertTrue(requests.get(0).contains("Basic "), requests::toString);
    }

    private void get(String resource) throws Exception {
        HttpWagon wagon = connect();
        try {
            wagon.getToStream(resource, new ByteArrayOutputStream());
        } finally {
            wagon.disconnect();
        }
    }

    private HttpWagon connect() throws Exception {
        ProxyInfo proxy = new ProxyInfo();
        proxy.setType("http");
        proxy.setHost("localhost");
        proxy.setPort(server.getAddress().getPort());
        HttpWagon wagon = new HttpWagon();
        wagon.connect(new Repository("test", "http://repository.invalid"), authentication(), proxy);
        return wagon;
    }

    private static AuthenticationInfo authentication() {
        AuthenticationInfo authentication = new AuthenticationInfo();
        authentication.setUserName("user");
        authentication.setPassword("secret");
        return authentication;
    }

    private static class CredentialsWagon extends HttpWagon {
        boolean hasCredentials(int port) {
            return getCredentialsProvider().getCredentials(new AuthScope("host", port), null) != null;
        }
    }

    private static void respond(HttpExchange exchange, int status) throws IOException {
        InputStream body = exchange.getRequestBody();
        while (body.read() >= 0) {
            // the client has to send the whole request before it reads the response
        }
        // the server of JDK 8 can drop a connection that is used again after a response without a body
        exchange.getResponseHeaders().set("Connection", "close");
        exchange.sendResponseHeaders(status, -1);
        exchange.close();
    }
}
