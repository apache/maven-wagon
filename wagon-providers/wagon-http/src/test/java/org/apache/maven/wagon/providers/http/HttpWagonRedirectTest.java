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

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import com.sun.net.httpserver.HttpServer;
import org.apache.maven.wagon.TransferFailedException;
import org.apache.maven.wagon.repository.Repository;
import org.apache.maven.wagon.shared.http.HttpConfiguration;
import org.apache.maven.wagon.shared.http.HttpMethodConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Settings which apply to the first request and to the redirected one.
 */
class HttpWagonRedirectTest {

    private static final String[] PROXY_PROPERTIES = {"http.proxyHost", "http.proxyPort", "http.nonProxyHosts"};

    private final String[] proxyValues = new String[PROXY_PROPERTIES.length];

    private final List<String> requests = new CopyOnWriteArrayList<>();

    private final HttpWagon wagon = new HttpWagon();

    private volatile String location;

    private HttpServer server;

    @TempDir
    private Path temp;

    @BeforeEach
    void startServer() throws IOException {
        for (int i = 0; i < PROXY_PROPERTIES.length; i++) {
            proxyValues[i] = System.getProperty(PROXY_PROPERTIES[i]);
        }
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            requests.add(exchange.getRequestURI().toString());
            exchange.getResponseHeaders().add("Connection", "close");
            if (exchange.getRequestURI().getPath().equals("/source")) {
                exchange.getResponseHeaders().add("Location", location);
                exchange.sendResponseHeaders(302, -1);
            } else {
                exchange.sendResponseHeaders(200, -1);
            }
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stopServer() throws Exception {
        for (int i = 0; i < PROXY_PROPERTIES.length; i++) {
            if (proxyValues[i] == null) {
                System.clearProperty(PROXY_PROPERTIES[i]);
            } else {
                System.setProperty(PROXY_PROPERTIES[i], proxyValues[i]);
            }
        }
        wagon.disconnect();
        server.stop(0);
    }

    @Test
    void redirectToAnotherHostUsesTheProxyOfTheJvm() throws Exception {
        System.setProperty("http.proxyHost", "127.0.0.1");
        System.setProperty("http.proxyPort", String.valueOf(server.getAddress().getPort()));
        System.setProperty("http.nonProxyHosts", "");
        location = "http://second.invalid/target";
        wagon.connect(new Repository("test", "http://first.invalid"));

        wagon.get("source", temp.resolve("file").toFile());

        assertEquals(2, requests.size());
        assertEquals("http://first.invalid/source", requests.get(0).replace(":80/", "/"));
        assertEquals("http://second.invalid/target", requests.get(1).replace(":80/", "/"));
    }

    @Test
    void relativeRedirectIsFollowed() throws Exception {
        location = "/target";
        wagon.connect(repository());

        wagon.get("source", temp.resolve("file").toFile());

        assertEquals(2, requests.size());
    }

    @Test
    void relativeRedirectIsRejectedIfConfigured() throws Exception {
        location = "/target";
        setParameter("http.protocol.reject-relative-redirect", "%b,true");
        wagon.connect(repository());

        assertThrows(
                TransferFailedException.class,
                () -> wagon.get("source", temp.resolve("file").toFile()));

        assertEquals(1, requests.size());
    }

    @Test
    void locationIsNormalizedUnlessConfigured() throws Exception {
        location = "/a//b";
        wagon.connect(repository());

        wagon.get("source", temp.resolve("file").toFile());
        setParameter("http.protocol.handle-uri-normalization", "false");
        wagon.get("source", temp.resolve("file").toFile());

        assertEquals(Arrays.asList("/source", "/a/b", "/source", "/a//b"), requests);
    }

    private void setParameter(String name, String value) {
        HttpMethodConfiguration parameters = new HttpMethodConfiguration();
        parameters.addParam(name, value);
        HttpConfiguration configuration = new HttpConfiguration();
        configuration.setAll(parameters);
        wagon.setHttpConfiguration(configuration);
    }

    private Repository repository() {
        return new Repository("test", "http://127.0.0.1:" + server.getAddress().getPort());
    }
}
