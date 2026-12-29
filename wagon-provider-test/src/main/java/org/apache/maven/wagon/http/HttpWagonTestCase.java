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
package org.apache.maven.wagon.http;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.GZIPOutputStream;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import org.apache.maven.wagon.FileTestUtils;
import org.apache.maven.wagon.ResourceDoesNotExistException;
import org.apache.maven.wagon.StreamingWagon;
import org.apache.maven.wagon.StreamingWagonTestCase;
import org.apache.maven.wagon.TransferFailedException;
import org.apache.maven.wagon.Wagon;
import org.apache.maven.wagon.WagonException;
import org.apache.maven.wagon.authentication.AuthenticationInfo;
import org.apache.maven.wagon.authorization.AuthorizationException;
import org.apache.maven.wagon.proxy.ProxyInfo;
import org.apache.maven.wagon.proxy.ProxyInfoProvider;
import org.apache.maven.wagon.repository.Repository;
import org.apache.maven.wagon.resource.Resource;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 *
 */
public abstract class HttpWagonTestCase extends StreamingWagonTestCase {
    public static final int SC_TOO_MANY_REQUESTS = 429;

    private HttpServer server;

    private static int getLocalPort(HttpServer server) {
        return server.getAddress().getPort();
    }

    protected void setupWagonTestingFixtures() throws Exception {
        // File round trip testing

        File file = FileTestUtils.createUniqueFile("local-repository", "test-resource");

        file.delete();

        file.getParentFile().mkdirs();

        File repositoryDirectory = getRepositoryDirectory();
        FileTestUtils.deleteDirectory(repositoryDirectory.toPath());
        repositoryDirectory.mkdirs();

        PutHandler putHandler = new PutHandler(repositoryDirectory);
        HttpHandler repositoryHandler = createRepositoryHandler(repositoryDirectory);

        server = startServer(exchange -> {
            if ("PUT".equals(exchange.getRequestMethod())) {
                putHandler.handle(exchange);
            } else {
                repositoryHandler.handle(exchange);
            }
        });
    }

    protected final int getTestRepositoryPort() {
        if (server == null) {
            return 0;
        }
        return getLocalPort(server);
    }

    /**
     * Creates the handler of the test repository. It answers every request except {@code PUT}, which stores the body
     * below the directory of the repository.
     *
     * @param repositoryDirectory the directory with the files of the repository
     * @return a handler that sends the files and lists the directories
     * @since 3.6.0
     */
    protected HttpHandler createRepositoryHandler(File repositoryDirectory) {
        return new FileHandler(repositoryDirectory);
    }

    /**
     * Returns the TLS configuration of the test servers.
     *
     * @return {@code null} for servers without TLS, which is the default
     * @throws Exception if the configuration cannot be created
     * @see #createSslContext(File, String)
     * @since 3.6.0
     */
    protected SSLContext getServerSslContext() throws Exception {
        return null;
    }

    /**
     * Creates a TLS configuration for {@link #getServerSslContext()}.
     *
     * @param keystore a JKS file with the certificate and the private key of the server
     * @param password the password of the file and of the key
     * @return the TLS configuration
     * @throws IOException if the file cannot be read
     * @throws GeneralSecurityException if the key cannot be used
     * @since 3.6.0
     */
    protected static SSLContext createSslContext(File keystore, String password)
            throws IOException, GeneralSecurityException {
        KeyStore keyStore = KeyStore.getInstance("JKS");
        try (InputStream in = Files.newInputStream(keystore.toPath())) {
            keyStore.load(in, password.toCharArray());
        }
        KeyManagerFactory factory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        factory.init(keyStore, password.toCharArray());
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(factory.getKeyManagers(), null, null);
        return context;
    }

    private HttpServer startServer(HttpHandler handler) throws Exception {
        return startServer(handler, getServerSslContext());
    }

    private static HttpServer startServer(HttpHandler handler, SSLContext sslContext) throws IOException {
        InetSocketAddress address = new InetSocketAddress("localhost", 0);
        HttpServer server;
        if (sslContext == null) {
            server = HttpServer.create(address, 0);
        } else {
            HttpsServer httpsServer = HttpsServer.create(address, 0);
            httpsServer.setHttpsConfigurator(new HttpsConfigurator(sslContext));
            server = httpsServer;
        }
        server.createContext("/", handler);
        // the default executor handles one request at a time, on the thread that accepts the connections
        server.setExecutor(Executors.newCachedThreadPool(task -> {
            Thread thread = new Thread(task, "test-http-server");
            thread.setDaemon(true);
            return thread;
        }));
        server.start();
        return server;
    }

    /**
     * Reads the rest of the request and answers it.
     */
    static void respond(HttpExchange exchange, int status, byte[] body) throws IOException {
        readFully(exchange.getRequestBody());
        if (body.length > 0 && !"HEAD".equals(exchange.getRequestMethod())) {
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
        } else {
            if (body.length > 0) {
                exchange.getResponseHeaders().set("Content-Length", Integer.toString(body.length));
            }
            // the server of JDK 8 can drop a connection that is used again after a response without a body
            exchange.getResponseHeaders().set("Connection", "close");
            exchange.sendResponseHeaders(status, -1);
        }
        exchange.close();
    }

    private static void respond(HttpExchange exchange, int status) throws IOException {
        respond(exchange, status, new byte[0]);
    }

    private static byte[] readFully(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int count;
        while ((count = in.read(buffer)) >= 0) {
            out.write(buffer, 0, count);
        }
        return out.toByteArray();
    }

    protected void tearDownWagonTestingFixtures() throws Exception {
        server.stop(0);
    }

    @Test
    public void testHttpHeaders() throws Exception {
        Properties headers = new Properties();
        headers.setProperty("User-Agent", "Maven-Wagon/1.0");

        StreamingWagon wagon = (StreamingWagon) getWagon();

        setHttpConfiguration(wagon, headers, new Properties());

        TestHeaderHandler handler = new TestHeaderHandler();
        HttpServer server = startServer(handler);

        wagon.connect(new Repository("id", getProtocol() + "://localhost:" + getLocalPort(server)));

        wagon.getToStream("resource", new ByteArrayOutputStream());

        wagon.disconnect();

        server.stop(0);

        assertEquals("Maven-Wagon/1.0", handler.headers.get("User-Agent"));
    }

    /**
     * test set of User-Agent as it's done by aether wagon connector with using setHttpHeaders
     */
    @Test
    public void testHttpHeadersWithCommonMethods() throws Exception {
        Properties properties = new Properties();
        properties.setProperty("User-Agent", "Maven-Wagon/1.0");

        StreamingWagon wagon = (StreamingWagon) getWagon();

        Method setHttpHeaders = wagon.getClass().getMethod("setHttpHeaders", Properties.class);
        setHttpHeaders.invoke(wagon, properties);

        TestHeaderHandler handler = new TestHeaderHandler();
        HttpServer server = startServer(handler);

        wagon.connect(new Repository("id", getProtocol() + "://localhost:" + getLocalPort(server)));

        wagon.getToStream("resource", new ByteArrayOutputStream());

        wagon.disconnect();

        server.stop(0);

        assertEquals("Maven-Wagon/1.0", handler.headers.get("User-Agent"));
    }

    @Test
    public void testUserAgentHeaderIsPresentByDefault() throws Exception {
        StreamingWagon wagon = (StreamingWagon) getWagon();
        TestHeaderHandler handler = new TestHeaderHandler();
        HttpServer server = startServer(handler);
        wagon.connect(new Repository("id", getProtocol() + "://localhost:" + getLocalPort(server)));
        wagon.getToStream("resource", new ByteArrayOutputStream());
        wagon.disconnect();
        server.stop(0);

        assertNotNull(
                handler.headers.get("User-Agent"), "default User-Agent header of wagon provider should be present");
    }

    @Test
    public void testUserAgentHeaderIsPresentOnlyOnceIfSetMultipleTimes() throws Exception {
        StreamingWagon wagon = (StreamingWagon) getWagon();

        // 1. set User-Agent header via HttpConfiguration
        Properties headers1 = new Properties();
        headers1.setProperty("User-Agent", "test-user-agent");
        setHttpConfiguration(wagon, headers1, new Properties());

        // 2. redundantly set User-Agent header via setHttpHeaders()
        Properties headers2 = new Properties();
        headers2.setProperty("User-Agent", "test-user-agent");
        Method setHttpHeaders = wagon.getClass().getMethod("setHttpHeaders", Properties.class);
        setHttpHeaders.invoke(wagon, headers2);

        TestHeaderHandler handler = new TestHeaderHandler();
        HttpServer server = startServer(handler);
        wagon.connect(new Repository("id", getProtocol() + "://localhost:" + getLocalPort(server)));
        wagon.getToStream("resource", new ByteArrayOutputStream());
        wagon.disconnect();
        server.stop(0);

        assertEquals("test-user-agent", handler.headers.get("User-Agent"));
    }

    protected abstract void setHttpConfiguration(StreamingWagon wagon, Properties headers, Properties params);

    private String getRepositoryUrl(HttpServer server) {
        return getProtocol() + "://localhost:" + getLocalPort(server);
    }

    @Test
    public void testGetForbidden() throws Exception {
        try {
            runTestGet(HttpURLConnection.HTTP_FORBIDDEN);
            fail();
        } catch (AuthorizationException e) {
            assertTrue(true);
        }
    }

    @Test
    public void testGet404() throws Exception {
        try {
            runTestGet(HttpURLConnection.HTTP_NOT_FOUND);
            fail();
        } catch (ResourceDoesNotExistException e) {
            assertTrue(true);
        }
    }

    @Test
    public void testGet500() throws Exception {
        try {
            runTestGet(HttpURLConnection.HTTP_INTERNAL_ERROR);
            fail();
        } catch (TransferFailedException e) {
            assertTrue(true);
        }
    }

    private void runTestGet(int status) throws Exception {
        StreamingWagon wagon = (StreamingWagon) getWagon();

        HttpServer server = startServer(exchange -> respond(exchange, status));

        String baseUrl = getRepositoryUrl(server);
        String resourceName = "resource";
        String serverReasonPhrase = getReasonPhrase(status);

        wagon.connect(new Repository("id", baseUrl));

        try {
            wagon.getToStream("resource", new ByteArrayOutputStream());
            fail();
        } catch (Exception e) {
            verifyWagonExceptionMessage(e, status, baseUrl + "/" + resourceName, serverReasonPhrase);
            throw e;
        } finally {
            wagon.disconnect();

            server.stop(0);
        }
    }

    @Test
    public void testResourceExistsForbidden() throws Exception {
        try {
            runTestResourceExists(HttpURLConnection.HTTP_FORBIDDEN);
            fail();
        } catch (AuthorizationException e) {
            assertTrue(true);
        }
    }

    @Test
    public void testResourceExists404() throws Exception {
        try {
            assertFalse(runTestResourceExists(HttpURLConnection.HTTP_NOT_FOUND));
        } catch (ResourceDoesNotExistException e) {
            assertTrue(true);
        }
    }

    @Test
    public void testResourceExists500() throws Exception {
        try {
            runTestResourceExists(HttpURLConnection.HTTP_INTERNAL_ERROR);
            fail();
        } catch (TransferFailedException e) {
            assertTrue(true);
        }
    }

    @Test
    public void testResourceExists429() throws Exception {
        try {
            StreamingWagon wagon = (StreamingWagon) getWagon();
            HttpServer server = startTooManyRequestsServer();
            wagon.connect(new Repository("id", getRepositoryUrl(server)));

            try {
                wagon.resourceExists("resource");
            } finally {
                wagon.disconnect();

                server.stop(0);
            }

            fail();
        } catch (TransferFailedException e) {
            assertTrue(true);
        }
    }

    private boolean runTestResourceExists(int status) throws Exception {
        StreamingWagon wagon = (StreamingWagon) getWagon();

        HttpServer server = startServer(exchange -> respond(exchange, status));

        wagon.connect(new Repository("id", getRepositoryUrl(server)));

        try {
            return wagon.resourceExists("resource");
        } finally {
            wagon.disconnect();

            server.stop(0);
        }
    }

    protected long getExpectedLastModifiedOnGet(Repository repository, Resource resource) {
        File file = new File(getRepositoryDirectory(), resource.getName());
        return (file.lastModified() / 1000) * 1000;
    }

    protected File getRepositoryDirectory() {
        return getTestFile("target/test-output/http-repository");
    }

    @Test
    public void testGzipGet() throws Exception {
        String localRepositoryPath = FileTestUtils.getTestOutputDir().toString();
        HttpServer server = startServer(exchange -> {
            File file = new File(localRepositoryPath, exchange.getRequestURI().getPath());
            String acceptEncoding = exchange.getRequestHeaders().getFirst("Accept-Encoding");
            if (acceptEncoding != null && acceptEncoding.contains("gzip")) {
                file = new File(file.getPath() + ".gz");
                exchange.getResponseHeaders().set("Content-Encoding", "gzip");
            }
            respond(exchange, HttpURLConnection.HTTP_OK, Files.readAllBytes(file.toPath()));
        });

        try {
            Wagon wagon = getWagon();

            Repository testRepository = new Repository("id", getRepositoryUrl(server));

            File sourceFile = new File(localRepositoryPath + "/gzip");

            sourceFile.deleteOnExit();

            String resName = "gzip-res.txt";
            String sourceContent = writeTestFile(sourceFile, resName);

            wagon.connect(testRepository);

            File destFile = FileTestUtils.createUniqueFile(getName(), getName());

            destFile.deleteOnExit();

            wagon.get("gzip/" + resName, destFile);

            wagon.disconnect();

            String destContent = new String(Files.readAllBytes(destFile.toPath()));

            assertEquals(sourceContent, destContent);
        } finally {
            server.stop(0);
        }
    }

    @Test
    public void testProxiedRequest() throws Exception {
        ProxyInfo proxyInfo = createProxyInfo();
        TestHeaderHandler handler = new TestHeaderHandler();

        runTestProxiedRequest(proxyInfo, handler);
    }

    @Test
    public void testProxiedRequestWithAuthentication() throws Exception {
        ProxyInfo proxyInfo = createProxyInfo();
        proxyInfo.setUserName("user");
        proxyInfo.setPassword("secret");
        AuthorizingProxyHandler handler = new AuthorizingProxyHandler();

        runTestProxiedRequest(proxyInfo, handler);

        assertTrue(handler.headers.containsKey("Proxy-Authorization"));

        if (supportProxyPreemptiveAuthentication()) {
            assertEquals(HttpURLConnection.HTTP_OK, handler.handlerRequestResponses.get(0).responseCode);
        } else {
            assertEquals(HttpURLConnection.HTTP_PROXY_AUTH, handler.handlerRequestResponses.get(0).responseCode);
            assertEquals(HttpURLConnection.HTTP_OK, handler.handlerRequestResponses.get(1).responseCode);
        }
    }

    @Test
    public void testProxiedRequestWithAuthenticationWithProvider() throws Exception {
        final ProxyInfo proxyInfo = createProxyInfo();
        proxyInfo.setUserName("user");
        proxyInfo.setPassword("secret");
        AuthorizingProxyHandler handler = new AuthorizingProxyHandler();

        ProxyInfoProvider proxyInfoProvider = new ProxyInfoProvider() {
            public ProxyInfo getProxyInfo(String protocol) {
                return proxyInfo;
            }
        };
        runTestProxiedRequestWithProvider(proxyInfoProvider, handler);

        assertTrue(handler.headers.containsKey("Proxy-Authorization"));

        if (supportProxyPreemptiveAuthentication()) {
            assertEquals(HttpURLConnection.HTTP_OK, handler.handlerRequestResponses.get(0).responseCode);
        } else {
            assertEquals(HttpURLConnection.HTTP_PROXY_AUTH, handler.handlerRequestResponses.get(0).responseCode);
            assertEquals(HttpURLConnection.HTTP_OK, handler.handlerRequestResponses.get(1).responseCode);
        }
    }

    @Test
    public void testRedirectGetToStream() throws Exception {
        StreamingWagon wagon = (StreamingWagon) getWagon();

        TestHeaderHandler handler = new TestHeaderHandler();
        HttpServer realServer = startServer(handler);

        String protocol = getProtocol();

        // protocol is wagon protocol but in fact dav is http(s)
        if (protocol.equals("dav")) {
            protocol = "http";
        }

        if (protocol.equals("davs")) {
            protocol = "https";
        }

        String redirectUrl = protocol + "://localhost:" + getLocalPort(realServer);

        RedirectHandler redirectHandler =
                new RedirectHandler("See Other", HttpURLConnection.HTTP_SEE_OTHER, redirectUrl, null);

        HttpServer redirectServer = startServer(redirectHandler);

        wagon.connect(new Repository("id", getRepositoryUrl(redirectServer)));

        File tmpResult = File.createTempFile("foo", "get");

        try (FileOutputStream fileOutputStream = new FileOutputStream(tmpResult)) {
            wagon.getToStream("resource", fileOutputStream);
            fileOutputStream.flush();
            fileOutputStream.close();
            String found = new String(Files.readAllBytes(tmpResult.toPath()));
            assertEquals("Hello, World!", found, "found:'" + found + "'");

            checkHandlerResult(redirectHandler.handlerRequestResponses, HttpURLConnection.HTTP_SEE_OTHER);
            checkHandlerResult(handler.handlerRequestResponses, HttpURLConnection.HTTP_OK);
        } finally {
            wagon.disconnect();

            redirectServer.stop(0);
            realServer.stop(0);

            tmpResult.delete();
        }
    }

    @Test
    public void testRedirectGet() throws Exception {
        StreamingWagon wagon = (StreamingWagon) getWagon();

        TestHeaderHandler handler = new TestHeaderHandler();
        HttpServer realServer = startServer(handler);

        String protocol = getProtocol();

        // protocol is wagon protocol but in fact dav is http(s)
        if (protocol.equals("dav")) {
            protocol = "http";
        }

        if (protocol.equals("davs")) {
            protocol = "https";
        }

        String redirectUrl = protocol + "://localhost:" + getLocalPort(realServer);

        RedirectHandler redirectHandler =
                new RedirectHandler("See Other", HttpURLConnection.HTTP_SEE_OTHER, redirectUrl, null);

        HttpServer redirectServer = startServer(redirectHandler);

        wagon.connect(new Repository("id", getRepositoryUrl(redirectServer)));

        File tmpResult = File.createTempFile("foo", "get");

        try {
            wagon.get("resource", tmpResult);
            String found = new String(Files.readAllBytes(tmpResult.toPath()));
            assertEquals("Hello, World!", found, "found:'" + found + "'");

            checkHandlerResult(redirectHandler.handlerRequestResponses, HttpURLConnection.HTTP_SEE_OTHER);
            checkHandlerResult(handler.handlerRequestResponses, HttpURLConnection.HTTP_OK);
        } finally {
            wagon.disconnect();

            redirectServer.stop(0);
            realServer.stop(0);

            tmpResult.delete();
        }
    }

    /**
     * Whether the provider under test keeps headers configured for a repository on that repository's origin when
     * following redirects. Providers that cannot do so return {@code false} and skip the corresponding tests.
     */
    protected boolean supportsOriginScopedHeaders() {
        return true;
    }

    @Test
    public void testRedirectToOtherOriginDropsConfiguredHeaders() throws Exception {
        assumeTrue(supportsOriginScopedHeaders());
        StreamingWagon wagon = (StreamingWagon) getWagon();

        Properties headers = new Properties();
        headers.setProperty("X-Wagon-Test", "secret");
        Method setHttpHeaders = wagon.getClass().getMethod("setHttpHeaders", Properties.class);
        setHttpHeaders.invoke(wagon, headers);

        TestHeaderHandler handler = new TestHeaderHandler();
        HttpServer realServer = startServer(handler);

        TestHeaderHandler redirectHandler = new TestHeaderHandler();
        // the redirecting server sits on another port and therefore is another origin than the real server
        RedirectRecordingHandler recordingRedirect = new RedirectRecordingHandler(
                redirectHandler, getRedirectProtocol() + "://localhost:" + getLocalPort(realServer));
        HttpServer redirectServer = startServer(recordingRedirect);

        wagon.connect(new Repository("id", getRepositoryUrl(redirectServer)));

        File tmpResult = File.createTempFile("foo", "get");
        try {
            wagon.get("resource", tmpResult);
            assertEquals("Hello, World!", new String(Files.readAllBytes(tmpResult.toPath())));

            assertEquals("secret", redirectHandler.headers.get("X-Wagon-Test"), "configured header on origin");
            assertFalse(
                    handler.headers.containsKey("X-Wagon-Test"),
                    "configured header must not be sent to the redirect target on another origin");
        } finally {
            wagon.disconnect();
            redirectServer.stop(0);
            realServer.stop(0);
            tmpResult.delete();
        }
    }

    @Test
    public void testRedirectWithinOriginKeepsConfiguredHeaders() throws Exception {
        assumeTrue(supportsOriginScopedHeaders());
        StreamingWagon wagon = (StreamingWagon) getWagon();

        Properties headers = new Properties();
        headers.setProperty("X-Wagon-Test", "secret");
        Method setHttpHeaders = wagon.getClass().getMethod("setHttpHeaders", Properties.class);
        setHttpHeaders.invoke(wagon, headers);

        TestHeaderHandler handler = new TestHeaderHandler();
        // redirect to a different path on the same server: same origin
        RedirectRecordingHandler redirecting = new RedirectRecordingHandler(handler, null);
        HttpServer server = startServer(redirecting);

        wagon.connect(new Repository("id", getRepositoryUrl(server)));

        File tmpResult = File.createTempFile("foo", "get");
        try {
            wagon.get("resource", tmpResult);
            assertEquals("Hello, World!", new String(Files.readAllBytes(tmpResult.toPath())));

            assertEquals(
                    "secret",
                    handler.headers.get("X-Wagon-Test"),
                    "configured header must be kept on a redirect within the same origin");
        } finally {
            wagon.disconnect();
            server.stop(0);
            tmpResult.delete();
        }
    }

    private String getRedirectProtocol() {
        String protocol = getProtocol();
        // protocol is wagon protocol but in fact dav is http(s)
        if (protocol.equals("dav")) {
            return "http";
        }
        if (protocol.equals("davs")) {
            return "https";
        }
        return protocol;
    }

    /**
     * Answers a request for {@code /resource} with a {@code 303 See Other} to {@code /redirected/resource}, either on
     * the given other server or, when no base URL is given, on the same server, and delegates every other request to
     * the given handler so that the headers of the redirected request can be inspected.
     */
    private static class RedirectRecordingHandler implements HttpHandler {
        private final TestHeaderHandler delegate;

        private final String redirectBaseUrl;

        RedirectRecordingHandler(TestHeaderHandler delegate, String redirectBaseUrl) {
            this.delegate = delegate;
            this.redirectBaseUrl = redirectBaseUrl;
        }

        @Override
        public void handle(HttpExchange exchange) throws IOException {
            String path = exchange.getRequestURI().getRawPath();
            if (path.startsWith("/redirected")) {
                delegate.handle(exchange);
                return;
            }
            delegate.recordHeaders(exchange);
            exchange.getResponseHeaders()
                    .set("Location", (redirectBaseUrl == null ? "" : redirectBaseUrl) + "/redirected" + path);
            respond(exchange, HttpURLConnection.HTTP_SEE_OTHER);
        }
    }

    @Test
    public void testRedirectPutFromStreamWithFullUrl() throws Exception {
        File repositoryDirectory = getRepositoryDirectory();
        FileTestUtils.deleteDirectory(repositoryDirectory.toPath());
        repositoryDirectory.mkdirs();

        PutHandler putHandler = new PutHandler(repositoryDirectory);

        HttpServer realServer = startServer(putHandler);

        String protocol = getProtocol();

        // protocol is wagon protocol but in fact dav is http(s)
        if (protocol.equals("dav")) {
            protocol = "http";
        }

        if (protocol.equals("davs")) {
            protocol = "https";
        }

        String redirectUrl = protocol + "://localhost:" + getLocalPort(realServer);

        RedirectHandler redirectHandler =
                new RedirectHandler("See Other", HttpURLConnection.HTTP_SEE_OTHER, redirectUrl, repositoryDirectory);

        HttpServer redirectServer = startServer(redirectHandler);

        try {
            StreamingWagon wagon = (StreamingWagon) getWagon();
            Repository repository = new Repository("foo", getRepositoryUrl(redirectServer));
            wagon.connect(repository);

            File sourceFile = new File(repositoryDirectory, "test-secured-put-resource");
            sourceFile.delete();
            assertFalse(sourceFile.exists());

            File tempFile = File.createTempFile("wagon", "tmp");
            tempFile.deleteOnExit();
            String content = "put top secret";
            Files.write(tempFile.toPath().toAbsolutePath(), content.getBytes(StandardCharsets.UTF_8));

            try (FileInputStream fileInputStream = new FileInputStream(tempFile)) {
                wagon.putFromStream(fileInputStream, "test-secured-put-resource", content.length(), -1);
                String actual =
                        new String(Files.readAllBytes(sourceFile.toPath().toAbsolutePath()), StandardCharsets.UTF_8);
                assertEquals(content, actual);

                checkRequestResponseForRedirectPutWithFullUrl(redirectHandler, putHandler);
            } finally {
                wagon.disconnect();
                tempFile.delete();
            }

        } finally {
            realServer.stop(0);
            redirectServer.stop(0);
        }
    }

    protected void checkRequestResponseForRedirectPutWithFullUrl(
            RedirectHandler redirectHandler, PutHandler putHandler) {
        checkHandlerResult(redirectHandler.handlerRequestResponses, HttpURLConnection.HTTP_SEE_OTHER);
        checkHandlerResult(putHandler.handlerRequestResponses, HttpURLConnection.HTTP_CREATED);
    }

    @Test
    public void testRedirectPutFromStreamRelativeUrl() throws Exception {
        File repositoryDirectory = getRepositoryDirectory();
        FileTestUtils.deleteDirectory(repositoryDirectory.toPath());
        repositoryDirectory.mkdirs();

        PutHandler putHandler = new PutHandler(repositoryDirectory);

        HttpServer realServer = startServer(putHandler);

        RedirectHandler redirectHandler = new RedirectHandler(
                "See Other", HttpURLConnection.HTTP_SEE_OTHER, "/redirectRequest/foo", repositoryDirectory);

        HttpServer redirectServer = startServer(redirectHandler);

        try {
            StreamingWagon wagon = (StreamingWagon) getWagon();
            Repository repository = new Repository("foo", getRepositoryUrl(redirectServer));
            wagon.connect(repository);

            File sourceFile = new File(repositoryDirectory, "/redirectRequest/foo/test-secured-put-resource");
            sourceFile.delete();
            assertFalse(sourceFile.exists());

            File tempFile = File.createTempFile("wagon", "tmp");
            tempFile.deleteOnExit();
            String content = "put top secret";
            Files.write(tempFile.toPath().toAbsolutePath(), content.getBytes(StandardCharsets.UTF_8));

            try (FileInputStream fileInputStream = new FileInputStream(tempFile)) {
                wagon.putFromStream(fileInputStream, "test-secured-put-resource", content.length(), -1);
                assertEquals(
                        content,
                        new String(Files.readAllBytes(sourceFile.toPath().toAbsolutePath()), StandardCharsets.UTF_8));

                checkRequestResponseForRedirectPutWithRelativeUrl(redirectHandler, putHandler);
            } finally {
                wagon.disconnect();
                tempFile.delete();
            }

        } finally {
            realServer.stop(0);
            redirectServer.stop(0);
        }
    }

    protected void checkRequestResponseForRedirectPutWithRelativeUrl(
            RedirectHandler redirectHandler, PutHandler putHandler) {
        checkHandlerResult(
                redirectHandler.handlerRequestResponses,
                HttpURLConnection.HTTP_SEE_OTHER,
                HttpURLConnection.HTTP_CREATED);
        checkHandlerResult(putHandler.handlerRequestResponses);
    }

    protected void checkHandlerResult(
            List<HandlerRequestResponse> handlerRequestResponses, int... expectedResponseCodes) {
        boolean success = true;
        if (handlerRequestResponses.size() == expectedResponseCodes.length) {
            for (int i = 0; i < expectedResponseCodes.length; i++) {
                success &= expectedResponseCodes[i] == handlerRequestResponses.get(i).responseCode;
            }
        }

        if (!success) {
            fail("expected " + expectedResponseCodes + ", got " + handlerRequestResponses);
        }
    }

    @Test
    public void testRedirectPutFileWithFullUrl() throws Exception {
        File repositoryDirectory = getRepositoryDirectory();
        FileTestUtils.deleteDirectory(repositoryDirectory.toPath());
        repositoryDirectory.mkdirs();

        PutHandler putHandler = new PutHandler(repositoryDirectory);

        HttpServer realServer = startServer(putHandler);

        String protocol = getProtocol();

        // protocol is wagon protocol but in fact dav is http(s)
        if (protocol.equals("dav")) {
            protocol = "http";
        }

        if (protocol.equals("davs")) {
            protocol = "https";
        }

        String redirectUrl = protocol + "://localhost:" + getLocalPort(realServer);

        RedirectHandler redirectHandler =
                new RedirectHandler("See Other", HttpURLConnection.HTTP_SEE_OTHER, redirectUrl, repositoryDirectory);

        HttpServer redirectServer = startServer(redirectHandler);

        try {
            StreamingWagon wagon = (StreamingWagon) getWagon();
            Repository repository = new Repository("foo", getRepositoryUrl(redirectServer));
            wagon.connect(repository);

            File sourceFile = new File(repositoryDirectory, "test-secured-put-resource");
            sourceFile.delete();
            assertFalse(sourceFile.exists());

            File tempFile = File.createTempFile("wagon", "tmp");
            tempFile.deleteOnExit();
            byte[] content = "put top secret".getBytes(StandardCharsets.UTF_8);
            Files.write(tempFile.toPath().toAbsolutePath(), content);

            try {
                wagon.put(tempFile, "test-secured-put-resource");
                assertArrayEquals(
                        content, Files.readAllBytes(sourceFile.toPath().toAbsolutePath()));

                checkRequestResponseForRedirectPutWithFullUrl(redirectHandler, putHandler);
            } finally {
                wagon.disconnect();
                tempFile.delete();
            }

        } finally {
            realServer.stop(0);
            redirectServer.stop(0);
        }
    }

    @Test
    public void testRedirectPutFileRelativeUrl() throws Exception {
        File repositoryDirectory = getRepositoryDirectory();
        FileTestUtils.deleteDirectory(repositoryDirectory.toPath());
        repositoryDirectory.mkdirs();

        PutHandler putHandler = new PutHandler(repositoryDirectory);

        HttpServer realServer = startServer(putHandler);

        RedirectHandler redirectHandler = new RedirectHandler(
                "See Other", HttpURLConnection.HTTP_SEE_OTHER, "/redirectRequest/foo", repositoryDirectory);

        HttpServer redirectServer = startServer(redirectHandler);

        try {
            StreamingWagon wagon = (StreamingWagon) getWagon();
            Repository repository = new Repository("foo", getRepositoryUrl(redirectServer));
            wagon.connect(repository);

            File sourceFile = new File(repositoryDirectory, "/redirectRequest/foo/test-secured-put-resource");
            sourceFile.delete();
            assertFalse(sourceFile.exists());

            File tempFile = File.createTempFile("wagon", "tmp");
            tempFile.deleteOnExit();
            byte[] content = "put top secret".getBytes(StandardCharsets.UTF_8);
            Files.write(tempFile.toPath().toAbsolutePath(), content);

            try {
                wagon.put(tempFile, "test-secured-put-resource");
                assertArrayEquals(
                        content, Files.readAllBytes(sourceFile.toPath().toAbsolutePath()));

                checkRequestResponseForRedirectPutWithRelativeUrl(redirectHandler, putHandler);
            } finally {
                wagon.disconnect();
                tempFile.delete();
            }

        } finally {
            realServer.stop(0);
            redirectServer.stop(0);
        }
    }

    @Test
    public void testRedirectPutFailureNonRepeatableStream() throws Exception {
        File repositoryDirectory = getRepositoryDirectory();
        FileTestUtils.deleteDirectory(repositoryDirectory.toPath());
        repositoryDirectory.mkdirs();

        RedirectHandler redirectHandler =
                new RedirectHandler("See Other", HttpURLConnection.HTTP_SEE_OTHER, "/redirectRequest/foo", null);

        HttpServer redirectServer = startServer(redirectHandler);

        try {
            StreamingWagon wagon = (StreamingWagon) getWagon();

            Properties params = new Properties();
            params.put("http.protocol.expect-continue", "%b,false");
            setHttpConfiguration(wagon, new Properties(), params);
            Repository repository = new Repository("foo", getRepositoryUrl(redirectServer));
            wagon.connect(repository);

            File sourceFile = new File(repositoryDirectory, "/redirectRequest/foo/test-secured-put-resource");
            sourceFile.delete();
            assertFalse(sourceFile.exists());

            File tempFile = File.createTempFile("wagon", "tmp");
            tempFile.deleteOnExit();
            String content = "put top secret";
            Files.write(tempFile.toPath().toAbsolutePath(), content.getBytes(StandardCharsets.UTF_8));

            try (FileInputStream fileInputStream = new FileInputStream(tempFile)) {
                wagon.putFromStream(fileInputStream, "test-secured-put-resource", content.length(), -1);
                // This does not behave as expected because LightweightWagon does buffering by default
                if (wagon.getClass().getName().contains("Lightweight")) {
                    assertTrue(true);
                } else {
                    fail();
                }
            } catch (TransferFailedException e) {
                assertTrue(true);
            } finally {
                wagon.disconnect();
                tempFile.delete();
            }

        } finally {
            redirectServer.stop(0);
        }
    }

    /**
     *
     */
    @SuppressWarnings("checkstyle:visibilitymodifier")
    public static class RedirectHandler implements HttpHandler {
        String reason;

        int retCode;

        String redirectUrl;

        File repositoryDirectory;

        public List<HandlerRequestResponse> handlerRequestResponses = Collections.synchronizedList(new ArrayList<>());

        RedirectHandler(String reason, int retCode, String redirectUrl, File repositoryDirectory) {
            this.reason = reason;
            this.retCode = retCode;
            this.redirectUrl = redirectUrl;
            this.repositoryDirectory = repositoryDirectory;
        }

        @Override
        public void handle(HttpExchange exchange) throws IOException {
            String path = exchange.getRequestURI().getRawPath();
            int status = this.retCode;
            if (path.contains("redirectRequest")) {
                status = new PutHandler(this.repositoryDirectory).store(exchange);
            } else {
                exchange.getResponseHeaders().set("Location", this.redirectUrl + path);
            }
            // before the client can see the response
            handlerRequestResponses.add(new HandlerRequestResponse(exchange.getRequestMethod(), status, path));
            respond(exchange, status);
        }
    }

    private void runTestProxiedRequest(ProxyInfo proxyInfo, TestHeaderHandler handler) throws Exception {
        HttpServer proxyServer = startServer(handler, null);

        proxyInfo.setPort(getLocalPort(proxyServer));

        System.out.println("start proxy on host/port " + proxyInfo.getHost() + "/" + proxyInfo.getPort()
                + " with non proxyHosts " + proxyInfo.getNonProxyHosts());

        try {
            StreamingWagon wagon = (StreamingWagon) getWagon();

            Repository testRepository = new Repository("id", "http://www.example.com/");

            String localRepositoryPath = FileTestUtils.getTestOutputDir().toString();
            File sourceFile = new File(localRepositoryPath, "test-proxied-resource");
            Files.write(sourceFile.toPath().toAbsolutePath(), "content".getBytes(StandardCharsets.UTF_8));

            wagon.connect(testRepository, proxyInfo);

            try {
                wagon.getToStream("test-proxied-resource", new ByteArrayOutputStream());

                // HttpClient 5 no longer sends the deprecated Proxy-Connection header.
                // Assert that the request actually reached the proxy instead.
                assertFalse(handler.handlerRequestResponses.isEmpty());
            } finally {
                System.setProperty("http.proxyHost", "");
                System.setProperty("http.proxyPort", "");
                wagon.disconnect();
            }
        } finally {
            proxyServer.stop(0);
        }
    }

    private void runTestProxiedRequestWithProvider(ProxyInfoProvider proxyInfoProvider, TestHeaderHandler handler)
            throws Exception {
        HttpServer proxyServer = startServer(handler, null);

        proxyInfoProvider.getProxyInfo(null).setPort(getLocalPort(proxyServer));

        System.out.println("start proxy on host/port "
                + proxyInfoProvider.getProxyInfo(null).getHost() + "/"
                + proxyInfoProvider.getProxyInfo(null).getPort() + " with non proxyHosts "
                + proxyInfoProvider.getProxyInfo(null).getNonProxyHosts());

        try {
            StreamingWagon wagon = (StreamingWagon) getWagon();

            Repository testRepository = new Repository("id", "http://www.example.com/");

            String localRepositoryPath = FileTestUtils.getTestOutputDir().toString();
            File sourceFile = new File(localRepositoryPath, "test-proxied-resource");
            Files.write(sourceFile.toPath().toAbsolutePath(), "content".getBytes(StandardCharsets.UTF_8));

            wagon.connect(testRepository, proxyInfoProvider);

            try {
                wagon.getToStream("test-proxied-resource", new ByteArrayOutputStream());

                // HttpClient 5 no longer sends the deprecated Proxy-Connection header.
                // Assert that the request actually reached the proxy instead.
                assertFalse(handler.handlerRequestResponses.isEmpty());
            } finally {
                System.setProperty("http.proxyHost", "");
                System.setProperty("http.proxyPort", "");
                wagon.disconnect();
            }
        } finally {
            proxyServer.stop(0);
        }
    }

    private ProxyInfo createProxyInfo() {
        ProxyInfo proxyInfo = new ProxyInfo();
        proxyInfo.setHost("localhost");
        proxyInfo.setNonProxyHosts(null);
        proxyInfo.setType("http");
        return proxyInfo;
    }

    @Test
    public void testSecuredGetUnauthorized() throws Exception {
        try {
            runTestSecuredGet(null);
            fail();
        } catch (AuthorizationException e) {
            assertTrue(true);
        }
    }

    @Test
    public void testSecuredGetWrongPassword() throws Exception {
        try {
            AuthenticationInfo authInfo = new AuthenticationInfo();
            authInfo.setUserName("user");
            authInfo.setPassword("admin");
            runTestSecuredGet(authInfo);
            fail();
        } catch (AuthorizationException e) {
            assertTrue(true);
        }
    }

    @Test
    public void testSecuredGet() throws Exception {
        AuthenticationInfo authInfo = new AuthenticationInfo();
        authInfo.setUserName("user");
        authInfo.setPassword("secret");
        runTestSecuredGet(authInfo);
    }

    public void runTestSecuredGet(AuthenticationInfo authInfo) throws Exception {
        String localRepositoryPath = FileTestUtils.getTestOutputDir().toString();
        TestSecurityHandler securityHandler = createSecurityHandler();
        securityHandler.setHandler(new FileHandler(new File(localRepositoryPath)));
        HttpServer server = startServer(securityHandler);

        try {
            StreamingWagon wagon = (StreamingWagon) getWagon();

            Repository testRepository = new Repository("id", getRepositoryUrl(server));

            File sourceFile = new File(localRepositoryPath, "test-secured-resource");
            Files.write(sourceFile.toPath().toAbsolutePath(), "top secret".getBytes(StandardCharsets.UTF_8));

            wagon.connect(testRepository, authInfo);

            File file = File.createTempFile("wagon-test", "txt");

            try {
                wagon.get("test-secured-resource", file);
            } finally {
                wagon.disconnect();
            }

            assertEquals("top secret", new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));

            securityHandler.awaitRecords();
            testPreemptiveAuthenticationGet(securityHandler, supportPreemptiveAuthenticationGet());

        } finally {
            server.stop(0);
        }
    }

    @Test
    public void testSecuredGetToStream() throws Exception {
        AuthenticationInfo authInfo = new AuthenticationInfo();
        authInfo.setUserName("user");
        authInfo.setPassword("secret");
        runTestSecuredGetToStream(authInfo);
    }

    public void runTestSecuredGetToStream(AuthenticationInfo authInfo) throws Exception {
        String localRepositoryPath = FileTestUtils.getTestOutputDir().toString();
        TestSecurityHandler securityHandler = createSecurityHandler();
        securityHandler.setHandler(new FileHandler(new File(localRepositoryPath)));
        HttpServer server = startServer(securityHandler);

        try {
            StreamingWagon wagon = (StreamingWagon) getWagon();

            Repository testRepository = new Repository("id", getRepositoryUrl(server));

            File sourceFile = new File(localRepositoryPath, "test-secured-resource");
            Files.write(sourceFile.toPath().toAbsolutePath(), "top secret".getBytes(StandardCharsets.US_ASCII));

            wagon.connect(testRepository, authInfo);

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try {
                wagon.getToStream("test-secured-resource", out);
            } finally {
                wagon.disconnect();
            }

            assertEquals("top secret", out.toString("US-ASCII"));

            securityHandler.awaitRecords();
            testPreemptiveAuthenticationGet(securityHandler, supportPreemptiveAuthenticationGet());
        } finally {
            server.stop(0);
        }
    }

    @Test
    public void testSecuredResourceExistsUnauthorized() throws Exception {
        try {
            runTestSecuredResourceExists(null);
            fail();
        } catch (AuthorizationException e) {
            assertTrue(true);
        }
    }

    @Test
    public void testSecuredResourceExistsWrongPassword() throws Exception {
        try {
            AuthenticationInfo authInfo = new AuthenticationInfo();
            authInfo.setUserName("user");
            authInfo.setPassword("admin");
            runTestSecuredResourceExists(authInfo);
        } catch (AuthorizationException e) {
            assertTrue(true);
        }
    }

    @Test
    public void testSecuredResourceExists() throws Exception {
        AuthenticationInfo authInfo = new AuthenticationInfo();
        authInfo.setUserName("user");
        authInfo.setPassword("secret");
        runTestSecuredResourceExists(authInfo);
    }

    public void runTestSecuredResourceExists(AuthenticationInfo authInfo) throws Exception {
        String localRepositoryPath = FileTestUtils.getTestOutputDir().toString();
        TestSecurityHandler securityHandler = createSecurityHandler();
        securityHandler.setHandler(new FileHandler(new File(localRepositoryPath)));
        HttpServer server = startServer(securityHandler);

        try {
            StreamingWagon wagon = (StreamingWagon) getWagon();

            Repository testRepository = new Repository("id", getRepositoryUrl(server));

            File sourceFile = new File(localRepositoryPath, "test-secured-resource-exists");
            Files.write(sourceFile.toPath().toAbsolutePath(), "top secret".getBytes(StandardCharsets.US_ASCII));

            wagon.connect(testRepository, authInfo);

            try {
                assertTrue(wagon.resourceExists("test-secured-resource-exists"));

                assertFalse(wagon.resourceExists("test-secured-resource-not-exists"));
            } finally {
                wagon.disconnect();
            }
        } finally {
            server.stop(0);
        }
    }

    private static String getReasonPhrase(int status) {
        switch (status) {
            case HttpURLConnection.HTTP_FORBIDDEN:
                return "Forbidden";
            case HttpURLConnection.HTTP_NOT_FOUND:
                return "Not Found";
            case HttpURLConnection.HTTP_INTERNAL_ERROR:
                return "Internal Server Error";
            default:
                throw new IllegalArgumentException("No reason phrase for status " + status);
        }
    }

    /**
     * Answers the first request with 429 and every later one with 500.
     */
    private HttpServer startTooManyRequestsServer() throws Exception {
        AtomicBoolean called = new AtomicBoolean();
        return startServer(exchange -> respond(
                exchange, called.getAndSet(true) ? HttpURLConnection.HTTP_INTERNAL_ERROR : SC_TOO_MANY_REQUESTS));
    }

    /**
     * Writes a file and a compressed one with other content, which tells whether the compressed file was used.
     *
     * @return the content of the compressed file
     */
    private String writeTestFile(File parent, String child) throws IOException {
        File file = new File(parent, child);
        file.getParentFile().mkdirs();
        file.deleteOnExit();
        Files.write(file.toPath(), child.getBytes(StandardCharsets.UTF_8));

        File compressed = new File(parent, child + ".gz");
        compressed.deleteOnExit();
        String content = compressed.getAbsolutePath();
        try (OutputStream out = new GZIPOutputStream(Files.newOutputStream(compressed.toPath()))) {
            out.write(content.getBytes());
        }
        return content;
    }

    @Test
    public void testPutForbidden() throws Exception {
        try {
            runTestPut(HttpURLConnection.HTTP_FORBIDDEN);
            fail();
        } catch (AuthorizationException e) {
            assertTrue(true);
        }
    }

    @Test
    public void testPut404() throws Exception {
        try {
            runTestPut(HttpURLConnection.HTTP_NOT_FOUND);
            fail();
        } catch (ResourceDoesNotExistException e) {
            assertTrue(true);
        }
    }

    @Test
    public void testPut500() throws Exception {
        try {
            runTestPut(HttpURLConnection.HTTP_INTERNAL_ERROR);
            fail();
        } catch (TransferFailedException e) {
            assertTrue(true);
        }
    }

    @Test
    public void testPut429() throws Exception {

        try {

            StreamingWagon wagon = (StreamingWagon) getWagon();
            HttpServer server = startTooManyRequestsServer();

            wagon.connect(new Repository("id", getRepositoryUrl(server)));

            File tempFile = File.createTempFile("wagon", "tmp");
            tempFile.deleteOnExit();
            Files.write(tempFile.toPath().toAbsolutePath(), "content".getBytes(StandardCharsets.US_ASCII));

            try {
                wagon.put(tempFile, "resource");
                fail();
            } finally {
                wagon.disconnect();

                server.stop(0);

                tempFile.delete();
            }

        } catch (TransferFailedException e) {
            assertTrue(true);
        }
    }

    private void runTestPut(int status) throws Exception {
        StreamingWagon wagon = (StreamingWagon) getWagon();

        HttpServer server = startServer(exchange -> respond(exchange, status));

        wagon.connect(new Repository("id", getRepositoryUrl(server)));

        File tempFile = File.createTempFile("wagon", "tmp");
        tempFile.deleteOnExit();
        Files.write(tempFile.toPath().toAbsolutePath(), "content".getBytes(StandardCharsets.US_ASCII));

        String baseUrl = getRepositoryUrl(server);
        String resourceName = "resource";
        String serverReasonPhrase = getReasonPhrase(status);

        try {
            wagon.put(tempFile, resourceName);
            fail();
        } catch (Exception e) {
            verifyWagonExceptionMessage(e, status, baseUrl + "/" + resourceName, serverReasonPhrase);
            throw e;
        } finally {
            wagon.disconnect();

            server.stop(0);

            tempFile.delete();
        }
    }

    @Test
    public void testSecuredPutUnauthorized() throws Exception {
        try {
            runTestSecuredPut(null);
            fail();
        } catch (AuthorizationException e) {
            assertTrue(true);
        }
    }

    @Test
    public void testSecuredPutWrongPassword() throws Exception {
        try {
            AuthenticationInfo authInfo = new AuthenticationInfo();
            authInfo.setUserName("user");
            authInfo.setPassword("admin");
            runTestSecuredPut(authInfo);
            fail();
        } catch (AuthorizationException e) {
            assertTrue(true);
        }
    }

    @Test
    public void testSecuredPut() throws Exception {
        AuthenticationInfo authInfo = new AuthenticationInfo();
        authInfo.setUserName("user");
        authInfo.setPassword("secret");
        runTestSecuredPut(authInfo);
    }

    public void runTestSecuredPut(AuthenticationInfo authInfo) throws Exception {
        runTestSecuredPut(authInfo, 1);
    }

    public void runTestSecuredPut(AuthenticationInfo authInfo, int putNumber) throws Exception {
        String localRepositoryPath = FileTestUtils.getTestOutputDir().toString();
        TestSecurityHandler sh = createSecurityHandler();

        PutHandler putHandler = new PutHandler(new File(localRepositoryPath));

        sh.setHandler(putHandler);
        HttpServer server = startServer(sh);

        StreamingWagon wagon = (StreamingWagon) getWagon();
        Repository testRepository = new Repository("id", getRepositoryUrl(server));
        wagon.connect(testRepository, authInfo);
        try {
            for (int i = 0; i < putNumber; i++) {
                File sourceFile = new File(localRepositoryPath, "test-secured-put-resource");
                sourceFile.delete();
                assertFalse(sourceFile.exists());

                File tempFile = File.createTempFile("wagon", "tmp");
                tempFile.deleteOnExit();
                byte[] content = "put top secret".getBytes(StandardCharsets.US_ASCII);
                Files.write(tempFile.toPath().toAbsolutePath(), content);

                try {
                    wagon.put(tempFile, "test-secured-put-resource");
                } finally {
                    tempFile.delete();
                }

                assertArrayEquals(
                        content, Files.readAllBytes(sourceFile.toPath().toAbsolutePath()));
            }
        } finally {
            wagon.disconnect();
            server.stop(0);
        }
        assertEquals(putNumber, putHandler.putCallNumber);
        sh.awaitRecords();
        testPreemptiveAuthenticationPut(sh, supportPreemptiveAuthenticationPut());
    }

    @Test
    public void testNonSecuredPutFromStream() throws Exception {
        AuthenticationInfo authInfo = new AuthenticationInfo();
        authInfo.setUserName("user");
        authInfo.setPassword("secret");
        runTestSecuredPutFromStream(authInfo, 1, false);
    }

    @Test
    public void testSecuredPutFromStream() throws Exception {
        AuthenticationInfo authInfo = new AuthenticationInfo();
        authInfo.setUserName("user");
        authInfo.setPassword("secret");
        runTestSecuredPutFromStream(authInfo, 1, true);
    }

    public void runTestSecuredPutFromStream(AuthenticationInfo authInfo, int putNumber, boolean addSecurityHandler)
            throws Exception {
        String localRepositoryPath = FileTestUtils.getTestOutputDir().toString();
        TestSecurityHandler sh = createSecurityHandler();

        PutHandler putHandler = new PutHandler(new File(localRepositoryPath));

        sh.setHandler(putHandler);
        HttpServer server = startServer(addSecurityHandler ? sh : putHandler);

        StreamingWagon wagon = (StreamingWagon) getWagon();
        Repository testRepository = new Repository("id", getRepositoryUrl(server));
        if (addSecurityHandler) {
            wagon.connect(testRepository, authInfo);
        } else {
            wagon.connect(testRepository);
        }
        try {
            for (int i = 0; i < putNumber; i++) {
                File sourceFile = new File(localRepositoryPath, "test-secured-put-resource");
                sourceFile.delete();
                assertFalse(sourceFile.exists());

                File tempFile = File.createTempFile("wagon", "tmp");
                tempFile.deleteOnExit();
                byte[] content = "put top secret".getBytes(StandardCharsets.UTF_8);
                Files.write(tempFile.toPath().toAbsolutePath(), content);

                try (FileInputStream fileInputStream = new FileInputStream(tempFile)) {
                    wagon.putFromStream(fileInputStream, "test-secured-put-resource", content.length, -1);
                } finally {
                    tempFile.delete();
                }

                assertArrayEquals(
                        content, Files.readAllBytes(sourceFile.toPath().toAbsolutePath()));
            }
        } finally {
            wagon.disconnect();
            server.stop(0);
        }
        assertEquals(putNumber, putHandler.putCallNumber);
        if (addSecurityHandler) {
            sh.awaitRecords();
            testPreemptiveAuthenticationPut(sh, supportPreemptiveAuthenticationPut());
        }

        // ensure we didn't use chunked transfer which doesn't work on ngnix
        for (DeployedResource deployedResource : putHandler.deployedResources) {
            if ("chunked".equalsIgnoreCase(deployedResource.transferEncoding)) {
                fail("deployedResource use chunked: " + deployedResource);
            }
        }
    }

    protected abstract boolean supportPreemptiveAuthenticationPut();

    protected abstract boolean supportPreemptiveAuthenticationGet();

    protected abstract boolean supportProxyPreemptiveAuthentication();

    public void testPreemptiveAuthenticationGet(TestSecurityHandler sh, boolean preemptive) {
        testPreemptiveAuthentication(sh, preemptive, HttpURLConnection.HTTP_OK);
    }

    public void testPreemptiveAuthenticationPut(TestSecurityHandler sh, boolean preemptive) {
        testPreemptiveAuthentication(sh, preemptive, HttpURLConnection.HTTP_CREATED);
    }

    public void testPreemptiveAuthentication(TestSecurityHandler sh, boolean preemptive, int statusCode) {

        if (preemptive) {
            assertEquals(
                    1, sh.handlerRequestResponses.size(), "not 1 security handler use " + sh.handlerRequestResponses);
            assertEquals(statusCode, sh.handlerRequestResponses.get(0).responseCode);
        } else {
            assertEquals(
                    2, sh.handlerRequestResponses.size(), "not 2 security handler use " + sh.handlerRequestResponses);
            assertEquals(HttpURLConnection.HTTP_UNAUTHORIZED, sh.handlerRequestResponses.get(0).responseCode);
            assertEquals(statusCode, sh.handlerRequestResponses.get(1).responseCode);
        }
    }

    static class DeployedResource {
        String httpMethod;

        String requestUri;

        String contentLength;

        String transferEncoding;

        DeployedResource() {
            // no op
        }

        @Override
        public String toString() {
            final StringBuilder sb = new StringBuilder();
            sb.append("DeployedResource");
            sb.append("{httpMethod='").append(httpMethod).append('\'');
            sb.append(", requestUri='").append(requestUri).append('\'');
            sb.append(", contentLength='").append(contentLength).append('\'');
            sb.append(", transferEncoding='").append(transferEncoding).append('\'');
            sb.append('}');
            return sb.toString();
        }
    }

    /**
     *
     */
    @SuppressWarnings("checkstyle:visibilitymodifier")
    public static class PutHandler implements HttpHandler {
        private final File resourceBase;

        public List<DeployedResource> deployedResources = Collections.synchronizedList(new ArrayList<>());

        public int putCallNumber = 0;

        public List<HandlerRequestResponse> handlerRequestResponses = Collections.synchronizedList(new ArrayList<>());

        public PutHandler(File repositoryDirectory) {
            this.resourceBase = repositoryDirectory;
        }

        @Override
        public void handle(HttpExchange exchange) throws IOException {
            int status = store(exchange);
            if (status == HttpURLConnection.HTTP_CREATED) {
                // before the client can see the response
                handlerRequestResponses.add(new HandlerRequestResponse(
                        exchange.getRequestMethod(),
                        status,
                        exchange.getRequestURI().getRawPath()));
            }
            respond(exchange, status);
        }

        /**
         * Stores the body of a {@code PUT} request. Other requests, such as {@code MKCOL}, have no effect.
         *
         * @return the status of the response
         */
        private int store(HttpExchange exchange) throws IOException {
            if (!"PUT".equals(exchange.getRequestMethod())) {
                return HttpURLConnection.HTTP_OK;
            }

            File file = new File(resourceBase, exchange.getRequestURI().getPath());
            file.getParentFile().mkdirs();
            Files.write(file.toPath(), readFully(exchange.getRequestBody()));
            putCallNumber++;
            DeployedResource deployedResource = new DeployedResource();

            deployedResource.httpMethod = exchange.getRequestMethod();
            deployedResource.requestUri = exchange.getRequestURI().getRawPath();
            deployedResource.transferEncoding = exchange.getRequestHeaders().getFirst("Transfer-Encoding");
            deployedResource.contentLength = exchange.getRequestHeaders().getFirst("Content-Length");
            deployedResources.add(deployedResource);
            return HttpURLConnection.HTTP_CREATED;
        }
    }

    private static class AuthorizingProxyHandler extends TestHeaderHandler {

        List<HandlerRequestResponse> handlerRequestResponses = Collections.synchronizedList(new ArrayList<>());

        @Override
        public void handle(HttpExchange exchange) throws IOException {
            System.out.println(" handle proxy request");
            boolean authorized = exchange.getRequestHeaders().containsKey("Proxy-Authorization");
            handlerRequestResponses.add(new HandlerRequestResponse(
                    exchange.getRequestMethod(),
                    authorized ? HttpURLConnection.HTTP_OK : HttpURLConnection.HTTP_PROXY_AUTH,
                    exchange.getRequestURI().getRawPath()));
            if (authorized) {
                super.handle(exchange);
            } else {
                exchange.getResponseHeaders()
                        .set("Proxy-Authenticate", "Basic realm=\"Squid proxy-caching web server\"");
                respond(exchange, HttpURLConnection.HTTP_PROXY_AUTH);
            }
        }
    }

    /**
     *
     */
    @SuppressWarnings("checkstyle:visibilitymodifier")
    private static class TestHeaderHandler implements HttpHandler {
        public volatile Map<String, String> headers = Collections.emptyMap();

        public List<HandlerRequestResponse> handlerRequestResponses = Collections.synchronizedList(new ArrayList<>());

        TestHeaderHandler() {}

        void recordHeaders(HttpExchange exchange) {
            // the server changes the case of the names
            Map<String, String> received = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            // multiple values for the same header key are concatenated separated by comma
            // otherwise we wouldn't notice headers with same key added multiple times
            exchange.getRequestHeaders().forEach((name, values) -> received.put(name, String.join(",", values)));
            headers = received;
        }

        @Override
        public void handle(HttpExchange exchange) throws IOException {
            recordHeaders(exchange);
            handlerRequestResponses.add(new HandlerRequestResponse(
                    exchange.getRequestMethod(),
                    HttpURLConnection.HTTP_OK,
                    exchange.getRequestURI().getRawPath()));

            exchange.getResponseHeaders().set("Content-Type", "text/plain");
            respond(exchange, HttpURLConnection.HTTP_OK, "Hello, World!".getBytes(StandardCharsets.US_ASCII));
        }
    }

    protected TestSecurityHandler createSecurityHandler() {
        return new TestSecurityHandler();
    }

    /**
     *
     */
    @SuppressWarnings("checkstyle:visibilitymodifier")
    public static class TestSecurityHandler implements HttpHandler {
        private static final String CREDENTIALS =
                "Basic " + Base64.getEncoder().encodeToString("user:secret".getBytes(StandardCharsets.US_ASCII));

        public List<HandlerRequestResponse> handlerRequestResponses = Collections.synchronizedList(new ArrayList<>());

        private HttpHandler handler;

        /**
         * Sets the handler of the requests with the credentials of the user {@code user}.
         */
        public void setHandler(HttpHandler handler) {
            this.handler = handler;
        }

        @Override
        public synchronized void handle(HttpExchange exchange) throws IOException {
            String method = exchange.getRequestMethod();
            String path = exchange.getRequestURI().getRawPath();
            if (CREDENTIALS.equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                handler.handle(exchange);
                handlerRequestResponses.add(new HandlerRequestResponse(method, exchange.getResponseCode(), path));
            } else {
                handlerRequestResponses.add(
                        new HandlerRequestResponse(method, HttpURLConnection.HTTP_UNAUTHORIZED, path));
                exchange.getResponseHeaders().set("WWW-Authenticate", "Basic realm=\"MyRealm\"");
                respond(exchange, HttpURLConnection.HTTP_UNAUTHORIZED);
            }
        }

        /**
         * Waits for the record of a request that is already answered, by taking the lock of
         * {@link #handle(HttpExchange)}.
         */
        synchronized void awaitRecords() {}
    }

    /**
     *
     */
    @SuppressWarnings("checkstyle:visibilitymodifier")
    public static class HandlerRequestResponse {
        public String method;

        public int responseCode;

        public String requestUri;

        private HandlerRequestResponse(String method, int responseCode, String requestUri) {
            this.method = method;
            this.responseCode = responseCode;
            this.requestUri = requestUri;
        }

        @Override
        public String toString() {
            final StringBuilder sb = new StringBuilder();
            sb.append("HandlerRequestResponse");
            sb.append("{method='").append(method).append('\'');
            sb.append(", responseCode=").append(responseCode);
            sb.append(", requestUri='").append(requestUri).append('\'');
            sb.append('}');
            return sb.toString();
        }
    }

    /**
     * Verify a WagonException message contains required format and context based on the status code we expected to
     * trigger it in the first place.
     * <p>
     * This implementation represents the most desired assertions, but HttpWagonTestCase sub-classes could override
     * this method if a specific wagon representation makes it impossible to meet these assertions.
     *
     * @param e               an instance of {@link WagonException}
     * @param forStatusCode   the response status code that triggered the exception
     * @param forUrl          the url that triggered the exception
     * @param forReasonPhrase the optional status line reason phrase the server returned
     */
    protected void verifyWagonExceptionMessage(Exception e, int forStatusCode, String forUrl, String forReasonPhrase) {
        // TODO: handle AuthenticationException for Wagon.connect() calls
        assertNotNull(e);
        try {
            assertTrue(e instanceof WagonException, "only verify instances of WagonException");

            String reasonPhrase;
            String assertMessageForBadMessage = "exception message not described properly";
            switch (forStatusCode) {
                case HttpURLConnection.HTTP_NOT_FOUND:
                    // TODO: add test for 410: Gone?
                    assertTrue(
                            e instanceof ResourceDoesNotExistException,
                            "404 not found response should throw ResourceDoesNotExistException");
                    reasonPhrase = (forReasonPhrase == null || forReasonPhrase.isEmpty())
                            ? " Not Found"
                            : (" " + forReasonPhrase);
                    assertEquals(
                            "resource missing at " + forUrl + ", status: 404" + reasonPhrase,
                            e.getMessage(),
                            assertMessageForBadMessage);
                    break;

                case HttpURLConnection.HTTP_UNAUTHORIZED:
                    // FIXME assumes Wagon.get()/put() returning 401 instead of Wagon.connect()
                    assertTrue(
                            e instanceof AuthorizationException,
                            "401 Unauthorized should throw AuthorizationException since "
                                    + " AuthenticationException is not explicitly declared as thrown from wagon "
                                    + "methods");
                    reasonPhrase = (forReasonPhrase == null || forReasonPhrase.isEmpty())
                            ? " Unauthorized"
                            : (" " + forReasonPhrase);
                    assertEquals(
                            "authentication failed for " + forUrl + ", status: 401" + reasonPhrase,
                            e.getMessage(),
                            assertMessageForBadMessage);
                    break;

                case HttpURLConnection.HTTP_PROXY_AUTH:
                    assertTrue(
                            e instanceof AuthorizationException,
                            "407 Proxy authentication required should throw AuthorizationException");
                    reasonPhrase = (forReasonPhrase == null || forReasonPhrase.isEmpty())
                            ? " Proxy Authentication Required"
                            : (" " + forReasonPhrase);
                    assertEquals(
                            "proxy authentication failed for " + forUrl + ", status: 407" + reasonPhrase,
                            e.getMessage(),
                            assertMessageForBadMessage);
                    break;

                case HttpURLConnection.HTTP_FORBIDDEN:
                    assertTrue(
                            e instanceof AuthorizationException, "403 Forbidden should throw AuthorizationException");
                    reasonPhrase = (forReasonPhrase == null || forReasonPhrase.isEmpty())
                            ? " Forbidden"
                            : (" " + forReasonPhrase);
                    assertEquals(
                            "authorization failed for " + forUrl + ", status: 403" + reasonPhrase,
                            e.getMessage(),
                            assertMessageForBadMessage);
                    break;

                default:
                    assertTrue(
                            e instanceof TransferFailedException,
                            "transfer failures should at least be wrapped in a TransferFailedException");
                    assertTrue(
                            forStatusCode >= HttpURLConnection.HTTP_BAD_REQUEST,
                            "expected status code for transfer failures should be >= 400");
                    reasonPhrase = forReasonPhrase == null ? "" : " " + forReasonPhrase;
                    assertEquals(
                            "transfer failed for " + forUrl + ", status: " + forStatusCode + reasonPhrase,
                            e.getMessage(),
                            assertMessageForBadMessage);
                    break;
            }
        } catch (AssertionError assertionError) {
            logger.error("Exception which failed assertions: ", e);
            throw assertionError;
        }
    }
}
