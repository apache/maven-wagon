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
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpServer;
import org.apache.maven.wagon.StreamWagon;
import org.apache.maven.wagon.Wagon;
import org.apache.maven.wagon.repository.Repository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Transfers files with the classes of the shaded jar only.
 */
class ShadedJarIT {
    private static final byte[] CONTENT = "content".getBytes(StandardCharsets.UTF_8);

    @TempDir
    Path directory;

    @Test
    void shadedJarContainsTheHttpClient() throws Exception {
        Path source = Files.write(directory.resolve("source"), CONTENT);
        Path target = directory.resolve("target");
        Map<String, byte[]> resources = new ConcurrentHashMap<>();
        HttpServer server = startServer(resources);
        Path shadedJar = Paths.get(System.getProperty("wagon.shadedJar"));
        try (URLClassLoader loader =
                new ShadedClassLoader(shadedJar.toUri().toURL(), getClass().getClassLoader())) {
            Wagon wagon = (Wagon)
                    loader.loadClass(HttpWagon.class.getName()).getConstructor().newInstance();
            wagon.connect(new Repository(
                    "test", "http://127.0.0.1:" + server.getAddress().getPort()));
            wagon.put(source.toFile(), "resource");
            wagon.get("resource", target.toFile());
            wagon.disconnect();
        } finally {
            server.stop(0);
        }

        assertArrayEquals(CONTENT, resources.get("/resource"));
        assertArrayEquals(CONTENT, Files.readAllBytes(target));
    }

    @Test
    void streamDownloadRecoversAfterRateLimit() throws Exception {
        checkDownload(Paths.get(System.getProperty("wagon.shadedJar")));
        String baseline = System.getProperty("wagon.baselineShadedJar");
        if (baseline != null) {
            checkDownload(Paths.get(baseline));
        }
    }

    private void checkDownload(Path jar) throws Exception {
        AtomicInteger requests = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/resource", exchange -> {
            try {
                if (requests.incrementAndGet() == 1) {
                    exchange.sendResponseHeaders(429, -1);
                } else {
                    exchange.sendResponseHeaders(200, CONTENT.length);
                    exchange.getResponseBody().write(CONTENT);
                }
            } finally {
                exchange.close();
            }
        });
        server.start();
        try (URLClassLoader loader =
                new ShadedClassLoader(jar.toUri().toURL(), getClass().getClassLoader())) {
            StreamWagon wagon = (StreamWagon)
                    loader.loadClass(HttpWagon.class.getName()).getConstructor().newInstance();
            wagon.connect(new Repository(
                    "test", "http://127.0.0.1:" + server.getAddress().getPort()));
            try {
                ByteArrayOutputStream output = new ByteArrayOutputStream();
                wagon.getToStream("resource", output);
                assertEquals(2, requests.get(), jar.toString());
                assertArrayEquals(CONTENT, output.toByteArray(), jar.toString());
            } finally {
                wagon.disconnect();
            }
        } finally {
            server.stop(0);
        }
    }

    private static HttpServer startServer(Map<String, byte[]> resources) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            if ("PUT".equals(exchange.getRequestMethod())) {
                byte[] body = new byte[CONTENT.length];
                try (InputStream input = exchange.getRequestBody()) {
                    int offset = 0;
                    int count;
                    while (offset < body.length && (count = input.read(body, offset, body.length - offset)) >= 0) {
                        offset += count;
                    }
                }
                resources.put(path, body);
                exchange.sendResponseHeaders(201, -1);
            } else {
                byte[] body = resources.get(path);
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
            exchange.close();
        });
        server.start();
        return server;
    }

    /**
     * Takes the provider from the shaded jar and hides the libraries which that jar has to contain.
     */
    private static final class ShadedClassLoader extends URLClassLoader {
        private ShadedClassLoader(URL shadedJar, ClassLoader parent) {
            super(new URL[] {shadedJar}, parent);
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (name.startsWith("org.apache.hc.") || name.startsWith("org.apache.maven.wagon.shared.http.")) {
                throw new ClassNotFoundException(name + " is not relocated");
            }
            if (!name.startsWith("org.apache.maven.wagon.providers.http.")) {
                return super.loadClass(name, resolve);
            }
            synchronized (getClassLoadingLock(name)) {
                Class<?> type = findLoadedClass(name);
                return type != null ? type : findClass(name);
            }
        }
    }
}
