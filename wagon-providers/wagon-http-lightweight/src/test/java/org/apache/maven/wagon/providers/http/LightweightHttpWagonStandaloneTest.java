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
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.DeflaterOutputStream;

import com.sun.net.httpserver.BasicAuthenticator;
import com.sun.net.httpserver.HttpContext;
import com.sun.net.httpserver.HttpServer;
import org.apache.maven.wagon.authentication.AuthenticationInfo;
import org.apache.maven.wagon.repository.Repository;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Uses the wagon without a container, which would inject the authenticator.
 */
class LightweightHttpWagonStandaloneTest {

    @Test
    void downloadsWithoutCredentials() throws Exception {
        HttpServer server = startServer(null);
        try {
            LightweightHttpWagon wagon = connect(server, null);

            assertEquals("content", get(wagon));

            wagon.disconnect();
        } finally {
            server.stop(0);
        }
    }

    @Test
    void keepsTheCredentialsOfEachThread() throws Exception {
        HttpServer first = startServer("first");
        HttpServer second = startServer("second");
        ExecutorService otherThread = Executors.newSingleThreadExecutor();
        try {
            LightweightHttpWagon firstWagon = connect(first, "first");
            LightweightHttpWagon secondWagon =
                    otherThread.submit(() -> connect(second, "second")).get();

            assertEquals("content", get(firstWagon));
            assertEquals("content", otherThread.submit(() -> get(secondWagon)).get());

            firstWagon.disconnect();
            otherThread
                    .submit(() -> {
                        secondWagon.disconnect();
                        return null;
                    })
                    .get();
        } finally {
            otherThread.shutdownNow();
            first.stop(0);
            second.stop(0);
        }
    }

    @Test
    void readsADeflatedResponse() throws Exception {
        ByteArrayOutputStream compressed = new ByteArrayOutputStream();
        try (DeflaterOutputStream deflater = new DeflaterOutputStream(compressed)) {
            deflater.write("content".getBytes(StandardCharsets.UTF_8));
        }
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            exchange.getResponseHeaders().set("Content-Encoding", "deflate");
            exchange.sendResponseHeaders(200, compressed.size());
            exchange.getResponseBody().write(compressed.toByteArray());
            exchange.close();
        });
        server.start();
        try {
            LightweightHttpWagon wagon = connect(server, null);

            assertEquals("content", get(wagon));

            wagon.disconnect();
        } finally {
            server.stop(0);
        }
    }

    private static HttpServer startServer(String user) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        HttpContext context = server.createContext("/", exchange -> {
            byte[] content = "content".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, content.length);
            exchange.getResponseBody().write(content);
            exchange.close();
        });
        if (user != null) {
            context.setAuthenticator(new BasicAuthenticator(user) {
                @Override
                public boolean checkCredentials(String name, String password) {
                    return user.equals(name) && "secret".equals(password);
                }
            });
        }
        server.start();
        return server;
    }

    private static LightweightHttpWagon connect(HttpServer server, String user) throws Exception {
        LightweightHttpWagon wagon = new LightweightHttpWagon();
        Repository repository = new Repository(
                "test",
                "http://" + server.getAddress().getAddress().getHostAddress() + ":"
                        + server.getAddress().getPort());
        AuthenticationInfo authenticationInfo = null;
        if (user != null) {
            authenticationInfo = new AuthenticationInfo();
            authenticationInfo.setUserName(user);
            authenticationInfo.setPassword("secret");
        }
        wagon.connect(repository, authenticationInfo);
        return wagon;
    }

    private static String get(LightweightHttpWagon wagon) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        wagon.getToStream("file", output);
        return output.toString("UTF-8");
    }
}
