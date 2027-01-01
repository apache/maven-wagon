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
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.apache.maven.wagon.authorization.AuthorizationException;
import org.apache.maven.wagon.proxy.ProxyInfo;
import org.apache.maven.wagon.repository.Repository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The server acts as a proxy that asks for authentication.
 */
class HttpWagonProxyAuthenticationTest {
    private HttpServer server;

    private final List<String> authorizations = new CopyOnWriteArrayList<>();

    private volatile String challenge;

    @BeforeEach
    void startProxy() throws Exception {
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", exchange -> {
            authorizations.add(String.valueOf(exchange.getRequestHeaders().getFirst("Proxy-Authorization")));
            exchange.getResponseHeaders().set("Proxy-Authenticate", challenge);
            respond(exchange, 407);
        });
        server.start();
    }

    @AfterEach
    void stopProxy() {
        server.stop(0);
    }

    @Test
    void sendsNoBasicCredentialsToAnNtlmProxy() {
        challenge = "NTLM";
        ProxyInfo proxy = proxy();
        proxy.setNtlmDomain("domain");

        assertThrows(AuthorizationException.class, () -> get(proxy));

        assertEquals("null", authorizations.get(0));
        assertTrue(authorizations.stream().anyMatch(value -> value.startsWith("NTLM ")), authorizations::toString);
        assertFalse(authorizations.stream().anyMatch(value -> value.startsWith("Basic ")), authorizations::toString);
    }

    @Test
    void sendsBasicCredentialsWithTheFirstRequest() {
        challenge = "Basic realm=\"proxy\"";

        assertThrows(AuthorizationException.class, () -> get(proxy()));

        assertTrue(authorizations.get(0).startsWith("Basic "), authorizations::toString);
    }

    private ProxyInfo proxy() {
        ProxyInfo proxy = new ProxyInfo();
        proxy.setType("http");
        proxy.setHost("localhost");
        proxy.setPort(server.getAddress().getPort());
        proxy.setUserName("user");
        proxy.setPassword("secret");
        return proxy;
    }

    private void get(ProxyInfo proxy) throws Exception {
        HttpWagon wagon = new HttpWagon();
        wagon.connect(new Repository("test", "http://repository.invalid"), proxy);
        try {
            wagon.getToStream("file", new ByteArrayOutputStream());
        } finally {
            wagon.disconnect();
        }
    }

    private static void respond(HttpExchange exchange, int status) throws IOException {
        // the server of JDK 8 can drop a connection that is used again after a response without a body
        exchange.getResponseHeaders().set("Connection", "close");
        exchange.sendResponseHeaders(status, -1);
        exchange.close();
    }
}
