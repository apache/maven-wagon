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

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLPeerUnverifiedException;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import org.apache.maven.wagon.TransferFailedException;
import org.apache.maven.wagon.http.HttpWagonTestCase;
import org.apache.maven.wagon.proxy.ProxyInfo;
import org.apache.maven.wagon.repository.Repository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A server with a certificate for {@code *.example.com} and {@code *.com}. A proxy leads every host name to it.
 */
class HttpsWagonHostnameTest {
    private final HttpWagon wagon = new HttpWagon();

    private HttpsServer server;

    private ServerSocket proxy;

    @TempDir
    private Path temp;

    @BeforeEach
    void start() throws Exception {
        server = HttpsServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setHttpsConfigurator(new HttpsConfigurator(Certificates.createContext()));
        server.createContext("/", exchange -> {
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.start();
        proxy = new ServerSocket(0, 0, InetAddress.getLoopbackAddress());
        daemon(() -> {
            while (true) {
                Socket client = proxy.accept();
                daemon(() -> tunnel(client));
            }
        });
    }

    @AfterEach
    void stop() throws Exception {
        wagon.disconnect();
        proxy.close();
        server.stop(0);
    }

    @Test
    void wildcardMatchesOneLabel() throws Exception {
        connect("a.example.com");

        wagon.get("file", temp.resolve("file").toFile());

        assertTrue(temp.resolve("file").toFile().exists());
    }

    @ParameterizedTest
    @ValueSource(strings = {"a.b.example.com", "example.com"})
    void wildcardMatchesNeitherTwoLabelsNorADomain(String host) throws Exception {
        connect(host);
        File file = temp.resolve("file").toFile();

        TransferFailedException e = assertThrows(TransferFailedException.class, () -> wagon.get("file", file));

        assertInstanceOf(SSLPeerUnverifiedException.class, e.getCause());
    }

    private void connect(String host) throws Exception {
        ProxyInfo info = new ProxyInfo();
        info.setType("https");
        info.setHost("127.0.0.1");
        info.setPort(proxy.getLocalPort());
        wagon.connect(new Repository("test", "https://" + host), info);
    }

    private void tunnel(Socket client) throws IOException {
        InputStream in = client.getInputStream();
        for (int newLines = 0; newLines < 2; ) {
            int c = in.read();
            newLines = c == '\n' ? newLines + 1 : c == '\r' ? newLines : 0;
        }
        client.getOutputStream().write("HTTP/1.1 200 OK\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
        Socket target =
                new Socket(server.getAddress().getAddress(), server.getAddress().getPort());
        daemon(() -> copy(target, client));
        copy(client, target);
    }

    private static void copy(Socket from, Socket to) throws IOException {
        try (InputStream in = from.getInputStream();
                OutputStream out = to.getOutputStream()) {
            byte[] buffer = new byte[4096];
            for (int n = in.read(buffer); n >= 0; n = in.read(buffer)) {
                out.write(buffer, 0, n);
            }
        }
    }

    private interface Task {
        void run() throws IOException;
    }

    private static void daemon(Task task) {
        Thread thread = new Thread(() -> {
            try {
                task.run();
            } catch (IOException e) {
                // a socket was closed
            }
        });
        thread.setDaemon(true);
        thread.start();
    }

    /** gives access to the protected method */
    private abstract static class Certificates extends HttpWagonTestCase {
        static SSLContext createContext() throws Exception {
            return createSslContext(new File("src/test/resources/ssl/wildcard-keystore"), "wagonhttp");
        }
    }
}
