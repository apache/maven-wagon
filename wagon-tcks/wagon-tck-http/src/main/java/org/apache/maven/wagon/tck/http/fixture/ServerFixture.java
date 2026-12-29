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

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.Comparator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static org.apache.maven.wagon.tck.http.util.TestUtil.getResource;

/**
 * An HTTP or HTTPS server with the files of {@link #SERVER_ROOT_RESOURCE_PATH}. The files below {@code /protected} need
 * the credentials of a user added with {@link #addUser(String, String)}.
 */
public class ServerFixture {
    private static final Logger LOGGER = LoggerFactory.getLogger(ServerFixture.class);

    public static final String SERVER_ROOT_RESOURCE_PATH = "default-server-root";

    // it seems that some JDKs have a problem if you use different key stores
    // so we gonna reuse the keystore which is is used in the wagon implementations already
    public static final String SERVER_SSL_KEYSTORE_RESOURCE_PATH = "ssl/keystore";

    public static final String SERVER_SSL_KEYSTORE_PASSWORD = "wagonhttp";

    public static final String SERVER_HOST = "localhost";

    private static final String PROTECTED_PATH = "/protected";

    private static final HttpHandler NOT_FOUND = new ErrorCodeHandler(HttpURLConnection.HTTP_NOT_FOUND, "Not Found");

    private final Path root;

    private final SSLContext sslContext;

    private final Map<String, HttpHandler> handlers = new ConcurrentHashMap<>();

    private final Map<String, String> authorizations = new ConcurrentHashMap<>();

    private HttpServer server;

    private ExecutorService executor;

    private int httpPort;

    public ServerFixture(final boolean ssl) throws URISyntaxException, IOException {
        root = getResource(SERVER_ROOT_RESOURCE_PATH).toPath();
        LOGGER.info("docroot: {}", root);
        sslContext = ssl ? createSslContext() : null;
    }

    private static SSLContext createSslContext() throws URISyntaxException, IOException {
        File keystore = getResource(SERVER_SSL_KEYSTORE_RESOURCE_PATH);
        LOGGER.info("TCK Keystore path: {}", keystore);
        System.setProperty("javax.net.ssl.keyStore", keystore.getAbsolutePath());
        System.setProperty("javax.net.ssl.trustStore", keystore.getAbsolutePath());

        char[] password = SERVER_SSL_KEYSTORE_PASSWORD.toCharArray();
        try (InputStream in = Files.newInputStream(keystore.toPath())) {
            KeyStore keyStore = KeyStore.getInstance("JKS");
            keyStore.load(in, password);
            KeyManagerFactory factory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            factory.init(keyStore, password);
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(factory.getKeyManagers(), null, null);
            return context;
        } catch (GeneralSecurityException e) {
            throw new IOException("Cannot use the keystore " + keystore, e);
        }
    }

    private static boolean isBelow(final String requested, final String path) {
        return requested.equals(path) || requested.startsWith(path + "/");
    }

    private void handle(final HttpExchange exchange) throws IOException {
        String requested = exchange.getRequestURI().getPath();
        if (isBelow(requested, PROTECTED_PATH) && !isAuthorized(exchange)) {
            exchange.getResponseHeaders().set("WWW-Authenticate", "Basic realm=\"Test Server\"");
            sendWithoutBody(exchange, HttpURLConnection.HTTP_UNAUTHORIZED);
        } else {
            findHandler(requested).handle(exchange);
        }
    }

    /**
     * Matches whole segments of a path. Before Java 27, the server of the JDK uses the handler for {@code /path} for
     * {@code /path.txt} too.
     */
    private HttpHandler findHandler(final String requested) {
        return handlers.entrySet().stream()
                .filter(entry -> isBelow(requested, entry.getKey()))
                .max(Comparator.comparingInt(entry -> entry.getKey().length()))
                .map(Map.Entry::getValue)
                .orElse(this::sendFile);
    }

    private boolean isAuthorized(final HttpExchange exchange) {
        String authorization = exchange.getRequestHeaders().getFirst("Authorization");
        return authorization != null && authorizations.containsValue(authorization);
    }

    private void sendFile(final HttpExchange exchange) throws IOException {
        String method = exchange.getRequestMethod();
        if (!"GET".equals(method) && !"HEAD".equals(method)) {
            exchange.getResponseHeaders().set("Allow", "GET, HEAD");
            sendWithoutBody(exchange, HttpURLConnection.HTTP_BAD_METHOD);
            return;
        }

        Path file =
                root.resolve(exchange.getRequestURI().getPath().substring(1)).normalize();
        if (!file.startsWith(root) || !Files.isRegularFile(file)) {
            NOT_FOUND.handle(exchange);
            return;
        }

        byte[] content = Files.readAllBytes(file);
        exchange.getResponseHeaders()
                .set(
                        "Last-Modified",
                        DateTimeFormatter.RFC_1123_DATE_TIME.format(
                                Files.getLastModifiedTime(file).toInstant().atOffset(ZoneOffset.UTC)));
        if ("HEAD".equals(method)) {
            exchange.getResponseHeaders().set("Content-Length", Integer.toString(content.length));
            sendWithoutBody(exchange, HttpURLConnection.HTTP_OK);
        } else if (content.length == 0) {
            // a length of 0 would announce content of unknown length
            sendWithoutBody(exchange, HttpURLConnection.HTTP_OK);
        } else {
            exchange.sendResponseHeaders(HttpURLConnection.HTTP_OK, content.length);
            exchange.getResponseBody().write(content);
            exchange.close();
        }
    }

    private static void sendWithoutBody(final HttpExchange exchange, final int code) throws IOException {
        InputStream request = exchange.getRequestBody();
        while (request.read() >= 0) {
            // the client can fail to read the response if the server closes the connection earlier
        }
        // the server of Java 8 can drop a persistent connection after a response without a body
        exchange.getResponseHeaders().set("Connection", "close");
        exchange.sendResponseHeaders(code, -1);
        exchange.close();
    }

    /**
     * Uses a handler instead of the files for a path and everything below it. Below {@code /protected}, the handler
     * receives only requests with the credentials of a user.
     *
     * @param path the path, which starts with a slash and is not the root
     * @param handler the handler, which has to send the response and to close the exchange before it returns
     */
    public void addHandler(final String path, final HttpHandler handler) {
        String prefix = path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
        if (!prefix.startsWith("/")) {
            throw new IllegalArgumentException("Not a path below the root: " + path);
        }
        handlers.put(prefix, handler);
        if (server != null) {
            server.createContext(prefix, this::handle);
        }
    }

    public void addUser(final String user, final String password) {
        byte[] credentials = (user + ":" + password).getBytes(StandardCharsets.UTF_8);
        authorizations.put(user, "Basic " + Base64.getEncoder().encodeToString(credentials));
    }

    public void stop() throws Exception {
        if (server != null) {
            server.stop(0);
            server = null;
            executor.shutdownNow();
        }
    }

    public void start() throws Exception {
        if (server != null) {
            return;
        }

        InetSocketAddress address = new InetSocketAddress(SERVER_HOST, 0);
        if (sslContext == null) {
            server = HttpServer.create(address, 0);
        } else {
            HttpsServer httpsServer = HttpsServer.create(address, 0);
            httpsServer.setHttpsConfigurator(new HttpsConfigurator(sslContext));
            server = httpsServer;
        }
        // a handler can block, and other requests have to be answered meanwhile
        executor = Executors.newCachedThreadPool();
        server.setExecutor(executor);
        server.createContext("/", this::handle);
        // for HttpExchange.getHttpContext()
        handlers.keySet().forEach(path -> server.createContext(path, this::handle));
        server.start();
        httpPort = server.getAddress().getPort();
    }

    public int getHttpPort() {
        return httpPort;
    }
}
