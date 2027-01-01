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

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.KeyStore;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import org.apache.maven.wagon.TransferFailedException;
import org.apache.maven.wagon.repository.Repository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HttpsWagonRedirectTest {
    private static final String ALLOW = "maven.wagon.http.allowInsecureRedirects";

    private final List<String> plainRequests = new CopyOnWriteArrayList<>();

    private final List<String> secureRequests = new CopyOnWriteArrayList<>();

    private final HttpWagon wagon = new HttpWagon();

    private volatile String location;

    private HttpServer plain;

    private HttpsServer secure;

    @TempDir
    private Path temp;

    @BeforeEach
    void start() throws Exception {
        InetSocketAddress address = new InetSocketAddress(InetAddress.getLoopbackAddress(), 0);
        plain = HttpServer.create(address, 0);
        plain.createContext("/", exchange -> respond(exchange, plainRequests));
        plain.start();
        SSLContext context = createContext();
        secure = HttpsServer.create(address, 0);
        secure.setHttpsConfigurator(new HttpsConfigurator(context));
        secure.createContext("/", exchange -> respond(exchange, secureRequests));
        secure.start();
        wagon.connect(new Repository(
                "test", "https://localhost:" + secure.getAddress().getPort()));
    }

    @AfterEach
    void stop() throws Exception {
        System.clearProperty(ALLOW);
        wagon.disconnect();
        secure.stop(0);
        plain.stop(0);
    }

    private void respond(HttpExchange exchange, List<String> requests) throws IOException {
        requests.add(exchange.getRequestMethod());
        exchange.getResponseHeaders().add("Connection", "close");
        boolean redirect = exchange.getRequestURI().getPath().equals("/source");
        if (redirect) {
            exchange.getResponseHeaders().add("Location", location);
        }
        exchange.sendResponseHeaders(redirect ? 302 : 200, -1);
        exchange.close();
    }

    private static SSLContext createContext() throws Exception {
        char[] password = "wagonhttp".toCharArray();
        KeyStore keyStore = KeyStore.getInstance("JKS");
        try (InputStream in = Files.newInputStream(Paths.get("src/test/resources/ssl/keystore"))) {
            keyStore.load(in, password);
        }
        KeyManagerFactory keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keys.init(keyStore, password);
        TrustManagerFactory trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(keyStore);
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(keys.getKeyManagers(), trust.getTrustManagers(), null);
        return context;
    }

    @Test
    void doesNotFollowARedirectWithoutTls() {
        location = "http://localhost:" + plain.getAddress().getPort() + "/target";

        assertThrows(
                TransferFailedException.class,
                () -> wagon.get("source", temp.resolve("file").toFile()));
        assertThrows(TransferFailedException.class, () -> wagon.resourceExists("source"));

        assertEquals(0, plainRequests.size());
        assertEquals(2, secureRequests.size());
    }

    @Test
    void doesNotUploadWithoutTls() throws Exception {
        location = "http://localhost:" + plain.getAddress().getPort() + "/target";
        Path file = Files.write(temp.resolve("upload"), new byte[] {1});

        assertThrows(TransferFailedException.class, () -> wagon.put(file.toFile(), "source"));

        assertEquals(0, plainRequests.size());
    }

    @Test
    void followsARedirectWithoutTlsIfConfigured() throws Exception {
        System.setProperty(ALLOW, "true");
        location = "http://localhost:" + plain.getAddress().getPort() + "/target";

        wagon.get("source", temp.resolve("file").toFile());
        assertTrue(wagon.resourceExists("source"));

        assertEquals(2, plainRequests.size());
    }

    @Test
    void followsARedirectWithTls() throws Exception {
        location = "https://localhost:" + secure.getAddress().getPort() + "/target";

        wagon.get("source", temp.resolve("file").toFile());
        location = "/target";
        wagon.get("source", temp.resolve("file").toFile());

        assertEquals(4, secureRequests.size());
    }
}
