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
import javax.servlet.ServletException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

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
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.GZIPOutputStream;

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
import org.eclipse.jetty.http.HttpStatus;
import org.eclipse.jetty.security.ConstraintMapping;
import org.eclipse.jetty.security.ConstraintSecurityHandler;
import org.eclipse.jetty.security.HashLoginService;
import org.eclipse.jetty.security.SecurityHandler;
import org.eclipse.jetty.security.UserStore;
import org.eclipse.jetty.security.authentication.BasicAuthenticator;
import org.eclipse.jetty.server.Connector;
import org.eclipse.jetty.server.HttpConfiguration;
import org.eclipse.jetty.server.HttpConnectionFactory;
import org.eclipse.jetty.server.Request;
import org.eclipse.jetty.server.Response;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.eclipse.jetty.server.handler.AbstractHandler;
import org.eclipse.jetty.server.handler.HandlerCollection;
import org.eclipse.jetty.servlet.DefaultServlet;
import org.eclipse.jetty.servlet.ServletContextHandler;
import org.eclipse.jetty.servlet.ServletHolder;
import org.eclipse.jetty.util.IO;
import org.eclipse.jetty.util.security.Constraint;
import org.eclipse.jetty.util.security.Password;
import org.eclipse.jetty.util.ssl.SslContextFactory;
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

    private Server server;
    private ServerConnector connector;

    // instead of Jetty, if createRepositoryHandler() returns a handler
    private HttpServer repositoryServer;

    /** @deprecated Wagon 4 does not use Jetty. */
    @Deprecated
    protected int getLocalPort(Server server) {
        Connector connector = server.getConnectors()[0];
        return ((ServerConnector) connector).getLocalPort();
    }

    protected void setupWagonTestingFixtures() throws Exception {
        // File round trip testing

        File file = FileTestUtils.createUniqueFile("local-repository", "test-resource");

        file.delete();

        file.getParentFile().mkdirs();

        File repositoryDirectory = getRepositoryDirectory();
        FileTestUtils.deleteDirectory(repositoryDirectory.toPath());
        repositoryDirectory.mkdirs();

        HttpHandler repositoryHandler = createRepositoryHandler(repositoryDirectory);
        if (repositoryHandler != null) {
            repositoryServer = startRepositoryServer(repositoryDirectory, repositoryHandler);
            return;
        }

        server = new Server();
        connector = addConnector(server);

        PutHandler putHandler = new PutHandler(repositoryDirectory);

        ServletContextHandler context = createContext(server, repositoryDirectory);
        HandlerCollection handlers = new HandlerCollection();
        handlers.addHandler(putHandler);
        handlers.addHandler(context);
        server.setHandler(handlers);

        server.start();
    }

    private HttpServer startRepositoryServer(File repositoryDirectory, HttpHandler handler) throws Exception {
        SSLContext sslContext = getServerSslContext();
        InetSocketAddress address = new InetSocketAddress("localhost", 0);
        HttpServer httpServer;
        if (sslContext == null) {
            httpServer = HttpServer.create(address, 0);
        } else {
            HttpsServer httpsServer = HttpsServer.create(address, 0);
            httpsServer.setHttpsConfigurator(new HttpsConfigurator(sslContext));
            httpServer = httpsServer;
        }
        httpServer.createContext("/", exchange -> {
            if (!"PUT".equals(exchange.getRequestMethod())) {
                handler.handle(exchange);
                return;
            }
            File file = new File(repositoryDirectory, exchange.getRequestURI().getPath());
            file.getParentFile().mkdirs();
            Files.copy(exchange.getRequestBody(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
            // the server of JDK 8 can drop a connection that is used again after a response without a body
            exchange.getResponseHeaders().set("Connection", "close");
            exchange.sendResponseHeaders(HttpURLConnection.HTTP_CREATED, -1);
            exchange.close();
        });
        // the default executor handles one request at a time, on the thread that accepts the connections
        httpServer.setExecutor(Executors.newCachedThreadPool(task -> {
            Thread thread = new Thread(task, "test-http-server");
            thread.setDaemon(true);
            return thread;
        }));
        httpServer.start();
        return httpServer;
    }

    protected final int getTestRepositoryPort() {
        if (repositoryServer != null) {
            return repositoryServer.getAddress().getPort();
        }
        if (server == null) {
            return 0;
        }
        return connector.getLocalPort();
    }

    /**
     * Creates the handler of the test repository. It answers every request except {@code PUT}, which stores the body
     * below the directory of the repository. A server with this handler does not use {@link #addConnector(Server)}, so
     * TLS needs {@link #getServerSslContext()}.
     *
     * @param repositoryDirectory the directory with the files of the repository
     * @return the handler, or {@code null} to use {@link #createContext(Server, File)}, which is the default; in
     *     Wagon 4, the default is a handler that sends the files and lists the directories
     * @since 3.6.0
     */
    protected HttpHandler createRepositoryHandler(File repositoryDirectory) {
        return null;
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

    /** @deprecated Override {@link #createRepositoryHandler(File)}, which Wagon 4 has too. */
    @Deprecated
    protected ServletContextHandler createContext(Server server, File repositoryDirectory) throws IOException {
        ServletContextHandler root = new ServletContextHandler(ServletContextHandler.SESSIONS);
        root.setResourceBase(repositoryDirectory.getAbsolutePath());
        ServletHolder servletHolder = new ServletHolder(new DefaultServlet());
        root.addServlet(servletHolder, "/*");
        return root;
    }

    protected void tearDownWagonTestingFixtures() throws Exception {
        if (repositoryServer != null) {
            repositoryServer.stop(0);
            repositoryServer = null;
            return;
        }
        server.stop();
    }

    @Test
    public void testHttpHeaders() throws Exception {
        Properties headers = new Properties();
        headers.setProperty("User-Agent", "Maven-Wagon/1.0");

        StreamingWagon wagon = (StreamingWagon) getWagon();

        setHttpConfiguration(wagon, headers, new Properties());

        Server server = new Server();
        TestHeaderHandler handler = new TestHeaderHandler();
        server.setHandler(handler);
        ServerConnector serverConnector = addConnector(server);
        server.start();

        wagon.connect(new Repository("id", getProtocol() + "://localhost:" + serverConnector.getLocalPort()));

        wagon.getToStream("resource", new ByteArrayOutputStream());

        wagon.disconnect();

        server.stop();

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

        Server server = new Server();
        ServerConnector serverConnector = addConnector(server);
        TestHeaderHandler handler = new TestHeaderHandler();
        server.setHandler(handler);
        addConnector(server);
        server.start();

        wagon.connect(new Repository("id", getProtocol() + "://localhost:" + serverConnector.getLocalPort()));

        wagon.getToStream("resource", new ByteArrayOutputStream());

        wagon.disconnect();

        server.stop();

        assertEquals("Maven-Wagon/1.0", handler.headers.get("User-Agent"));
    }

    @Test
    public void testUserAgentHeaderIsPresentByDefault() throws Exception {
        StreamingWagon wagon = (StreamingWagon) getWagon();
        Server server = new Server();
        TestHeaderHandler handler = new TestHeaderHandler();
        server.setHandler(handler);
        addConnector(server);
        server.start();
        wagon.connect(new Repository("id", getProtocol() + "://localhost:" + getLocalPort(server)));
        wagon.getToStream("resource", new ByteArrayOutputStream());
        wagon.disconnect();
        server.stop();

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

        Server server = new Server();
        TestHeaderHandler handler = new TestHeaderHandler();
        server.setHandler(handler);
        addConnector(server);
        server.start();
        wagon.connect(new Repository("id", getProtocol() + "://localhost:" + getLocalPort(server)));
        wagon.getToStream("resource", new ByteArrayOutputStream());
        wagon.disconnect();
        server.stop();

        assertEquals("test-user-agent", handler.headers.get("User-Agent"));
    }

    protected abstract void setHttpConfiguration(StreamingWagon wagon, Properties headers, Properties params);

    /** @deprecated Override {@link #getServerSslContext()} for a server with TLS, which Wagon 4 has too. */
    @Deprecated
    protected ServerConnector addConnector(Server server) {
        SSLContext sslContext;
        try {
            sslContext = getServerSslContext();
        } catch (Exception e) {
            throw new IllegalStateException("Cannot create the TLS configuration", e);
        }
        ServerConnector serverConnector;
        if (sslContext == null) {
            serverConnector = new ServerConnector(server, new HttpConnectionFactory(new HttpConfiguration()));
        } else {
            SslContextFactory.Server sslContextFactory = new SslContextFactory.Server();
            sslContextFactory.setSslContext(sslContext);
            serverConnector = new ServerConnector(server, sslContextFactory);
        }
        serverConnector.setHost("localhost");
        server.addConnector(serverConnector);
        return serverConnector;
    }

    /** @deprecated Wagon 4 does not use Jetty. */
    @Deprecated
    protected String getRepositoryUrl(Server server) {
        int localPort = getLocalPort(server);
        return getProtocol() + "://localhost:" + localPort;
    }

    @Test
    public void testGetForbidden() throws Exception {
        try {
            runTestGet(HttpServletResponse.SC_FORBIDDEN);
            fail();
        } catch (AuthorizationException e) {
            assertTrue(true);
        }
    }

    @Test
    public void testGet404() throws Exception {
        try {
            runTestGet(HttpServletResponse.SC_NOT_FOUND);
            fail();
        } catch (ResourceDoesNotExistException e) {
            assertTrue(true);
        }
    }

    @Test
    public void testGet500() throws Exception {
        try {
            runTestGet(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
            fail();
        } catch (TransferFailedException e) {
            assertTrue(true);
        }
    }

    private void runTestGet(int status) throws Exception {
        StreamingWagon wagon = (StreamingWagon) getWagon();

        Server server = createStatusServer(status);
        server.start();

        String baseUrl = getRepositoryUrl(server);
        String resourceName = "resource";
        String serverReasonPhrase = HttpStatus.getCode(status).getMessage();

        wagon.connect(new Repository("id", baseUrl));

        try {
            wagon.getToStream("resource", new ByteArrayOutputStream());
            fail();
        } catch (Exception e) {
            verifyWagonExceptionMessage(e, status, baseUrl + "/" + resourceName, serverReasonPhrase);
            throw e;
        } finally {
            wagon.disconnect();

            server.stop();
        }
    }

    @Test
    public void testResourceExistsForbidden() throws Exception {
        try {
            runTestResourceExists(HttpServletResponse.SC_FORBIDDEN);
            fail();
        } catch (AuthorizationException e) {
            assertTrue(true);
        }
    }

    @Test
    public void testResourceExists404() throws Exception {
        try {
            assertFalse(runTestResourceExists(HttpServletResponse.SC_NOT_FOUND));
        } catch (ResourceDoesNotExistException e) {
            assertTrue(true);
        }
    }

    @Test
    public void testResourceExists500() throws Exception {
        try {
            runTestResourceExists(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
            fail();
        } catch (TransferFailedException e) {
            assertTrue(true);
        }
    }

    @Test
    public void testResourceExists429() throws Exception {
        try {

            final AtomicBoolean called = new AtomicBoolean();

            AbstractHandler handler = new AbstractHandler() {
                public void handle(
                        String target, Request baseRequest, HttpServletRequest request, HttpServletResponse response)
                        throws IOException, ServletException {
                    if (called.get()) {
                        response.setStatus(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
                        baseRequest.setHandled(true);
                    } else {
                        called.set(true);
                        response.setStatus(SC_TOO_MANY_REQUESTS);
                        baseRequest.setHandled(true);
                    }
                }
            };

            StreamingWagon wagon = (StreamingWagon) getWagon();
            Server server = new Server();
            server.setHandler(handler);
            addConnector(server);
            server.start();
            wagon.connect(new Repository("id", getRepositoryUrl(server)));

            try {
                wagon.resourceExists("resource");
            } finally {
                wagon.disconnect();

                server.stop();
            }

            fail();
        } catch (TransferFailedException e) {
            assertTrue(true);
        }
    }

    private boolean runTestResourceExists(int status) throws Exception {
        StreamingWagon wagon = (StreamingWagon) getWagon();

        Server server = createStatusServer(status);
        server.start();

        wagon.connect(new Repository("id", getRepositoryUrl(server)));

        try {
            return wagon.resourceExists("resource");
        } finally {
            wagon.disconnect();

            server.stop();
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
        Server server = new Server();

        String localRepositoryPath = FileTestUtils.getTestOutputDir().toString();
        ServletContextHandler root = new ServletContextHandler(ServletContextHandler.SESSIONS);
        root.setResourceBase(localRepositoryPath);
        ServletHolder servletHolder = new ServletHolder(new DefaultServlet());
        servletHolder.setInitParameter("gzip", "true");
        servletHolder.setInitParameter("precompressed", "true");
        root.addServlet(servletHolder, "/*");
        addConnector(server);
        server.setHandler(root);
        server.start();

        try {
            Wagon wagon = getWagon();

            Repository testRepository = new Repository("id", getRepositoryUrl(server));

            File sourceFile = new File(localRepositoryPath + "/gzip");

            sourceFile.deleteOnExit();

            String resName = "gzip-res.txt";
            String sourceContent = writeTestFile(sourceFile, resName, "gzip");

            wagon.connect(testRepository);

            File destFile = FileTestUtils.createUniqueFile(getName(), getName());

            destFile.deleteOnExit();

            wagon.get("gzip/" + resName, destFile);

            wagon.disconnect();

            String destContent = new String(Files.readAllBytes(destFile.toPath()));

            assertEquals(sourceContent, destContent);
        } finally {
            server.stop();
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
            assertEquals(HttpServletResponse.SC_OK, handler.handlerRequestResponses.get(0).responseCode);
        } else {
            assertEquals(
                    HttpServletResponse.SC_PROXY_AUTHENTICATION_REQUIRED,
                    handler.handlerRequestResponses.get(0).responseCode);
            assertEquals(HttpServletResponse.SC_OK, handler.handlerRequestResponses.get(1).responseCode);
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
            assertEquals(HttpServletResponse.SC_OK, handler.handlerRequestResponses.get(0).responseCode);
        } else {
            assertEquals(
                    HttpServletResponse.SC_PROXY_AUTHENTICATION_REQUIRED,
                    handler.handlerRequestResponses.get(0).responseCode);
            assertEquals(HttpServletResponse.SC_OK, handler.handlerRequestResponses.get(1).responseCode);
        }
    }

    @Test
    public void testRedirectGetToStream() throws Exception {
        StreamingWagon wagon = (StreamingWagon) getWagon();

        Server realServer = new Server();
        TestHeaderHandler handler = new TestHeaderHandler();

        realServer.setHandler(handler);
        addConnector(realServer);
        realServer.start();

        Server redirectServer = new Server();

        addConnector(redirectServer);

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
                new RedirectHandler("See Other", HttpServletResponse.SC_SEE_OTHER, redirectUrl, null);

        redirectServer.setHandler(redirectHandler);

        redirectServer.start();

        wagon.connect(new Repository("id", getRepositoryUrl(redirectServer)));

        File tmpResult = File.createTempFile("foo", "get");

        try (FileOutputStream fileOutputStream = new FileOutputStream(tmpResult)) {
            wagon.getToStream("resource", fileOutputStream);
            fileOutputStream.flush();
            fileOutputStream.close();
            String found = new String(Files.readAllBytes(tmpResult.toPath()));
            assertEquals("Hello, World!", found, "found:'" + found + "'");

            checkHandlerResult(redirectHandler.handlerRequestResponses, HttpServletResponse.SC_SEE_OTHER);
            checkHandlerResult(handler.handlerRequestResponses, HttpServletResponse.SC_OK);
        } finally {
            wagon.disconnect();

            redirectServer.stop();
            realServer.stop();

            tmpResult.delete();
        }
    }

    @Test
    public void testRedirectGet() throws Exception {
        StreamingWagon wagon = (StreamingWagon) getWagon();

        Server realServer = new Server();
        TestHeaderHandler handler = new TestHeaderHandler();

        realServer.setHandler(handler);
        addConnector(realServer);
        realServer.start();

        Server redirectServer = new Server();

        addConnector(redirectServer);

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
                new RedirectHandler("See Other", HttpServletResponse.SC_SEE_OTHER, redirectUrl, null);

        redirectServer.setHandler(redirectHandler);

        redirectServer.start();

        wagon.connect(new Repository("id", getRepositoryUrl(redirectServer)));

        File tmpResult = File.createTempFile("foo", "get");

        try {
            wagon.get("resource", tmpResult);
            String found = new String(Files.readAllBytes(tmpResult.toPath()));
            assertEquals("Hello, World!", found, "found:'" + found + "'");

            checkHandlerResult(redirectHandler.handlerRequestResponses, HttpServletResponse.SC_SEE_OTHER);
            checkHandlerResult(handler.handlerRequestResponses, HttpServletResponse.SC_OK);
        } finally {
            wagon.disconnect();

            redirectServer.stop();
            realServer.stop();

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

        Server realServer = new Server();
        TestHeaderHandler handler = new TestHeaderHandler();
        realServer.setHandler(handler);
        addConnector(realServer);
        realServer.start();

        Server redirectServer = new Server();
        addConnector(redirectServer);
        TestHeaderHandler redirectHandler = new TestHeaderHandler();
        // the redirecting server sits on another port and therefore is another origin than the real server
        RedirectRecordingHandler recordingRedirect = new RedirectRecordingHandler(
                redirectHandler, getRedirectProtocol() + "://localhost:" + getLocalPort(realServer));
        redirectServer.setHandler(recordingRedirect);
        redirectServer.start();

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
            redirectServer.stop();
            realServer.stop();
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

        Server server = new Server();
        addConnector(server);
        TestHeaderHandler handler = new TestHeaderHandler();
        // redirect to a different path on the same server: same origin
        RedirectRecordingHandler redirecting = new RedirectRecordingHandler(handler, null);
        server.setHandler(redirecting);
        server.start();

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
            server.stop();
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
    private static class RedirectRecordingHandler extends AbstractHandler {
        private final AbstractHandler delegate;

        private final String redirectBaseUrl;

        RedirectRecordingHandler(AbstractHandler delegate, String redirectBaseUrl) {
            this.delegate = delegate;
            this.redirectBaseUrl = redirectBaseUrl;
        }

        public void handle(String target, Request baseRequest, HttpServletRequest request, HttpServletResponse response)
                throws IOException, ServletException {
            if (!request.getRequestURI().startsWith("/redirected")) {
                delegate.handle(target, baseRequest, request, response);
                if (redirectBaseUrl == null) {
                    response.reset();
                    response.setStatus(HttpServletResponse.SC_SEE_OTHER);
                    response.setHeader("Location", "/redirected" + request.getRequestURI());
                    baseRequest.setHandled(true);
                    return;
                }
                response.reset();
                response.setStatus(HttpServletResponse.SC_SEE_OTHER);
                response.setHeader("Location", redirectBaseUrl + "/redirected" + request.getRequestURI());
                baseRequest.setHandled(true);
                return;
            }
            delegate.handle(target, baseRequest, request, response);
        }
    }

    @Test
    public void testRedirectPutFromStreamWithFullUrl() throws Exception {
        Server realServer = new Server();

        addConnector(realServer);

        File repositoryDirectory = getRepositoryDirectory();
        FileTestUtils.deleteDirectory(repositoryDirectory.toPath());
        repositoryDirectory.mkdirs();

        PutHandler putHandler = new PutHandler(repositoryDirectory);

        realServer.setHandler(putHandler);

        realServer.start();

        Server redirectServer = new Server();

        addConnector(redirectServer);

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
                new RedirectHandler("See Other", HttpServletResponse.SC_SEE_OTHER, redirectUrl, repositoryDirectory);

        redirectServer.setHandler(redirectHandler);

        redirectServer.start();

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
            realServer.stop();
            redirectServer.stop();
        }
    }

    protected void checkRequestResponseForRedirectPutWithFullUrl(
            RedirectHandler redirectHandler, PutHandler putHandler) {
        checkHandlerResult(redirectHandler.handlerRequestResponses, HttpServletResponse.SC_SEE_OTHER);
        checkHandlerResult(putHandler.handlerRequestResponses, HttpServletResponse.SC_CREATED);
    }

    @Test
    public void testRedirectPutFromStreamRelativeUrl() throws Exception {
        Server realServer = new Server();
        addConnector(realServer);
        File repositoryDirectory = getRepositoryDirectory();
        FileTestUtils.deleteDirectory(repositoryDirectory.toPath());
        repositoryDirectory.mkdirs();

        PutHandler putHandler = new PutHandler(repositoryDirectory);

        realServer.setHandler(putHandler);

        realServer.start();

        Server redirectServer = new Server();

        addConnector(redirectServer);

        RedirectHandler redirectHandler = new RedirectHandler(
                "See Other", HttpServletResponse.SC_SEE_OTHER, "/redirectRequest/foo", repositoryDirectory);

        redirectServer.setHandler(redirectHandler);

        redirectServer.start();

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
            realServer.stop();
            redirectServer.stop();
        }
    }

    protected void checkRequestResponseForRedirectPutWithRelativeUrl(
            RedirectHandler redirectHandler, PutHandler putHandler) {
        checkHandlerResult(
                redirectHandler.handlerRequestResponses,
                HttpServletResponse.SC_SEE_OTHER,
                HttpServletResponse.SC_CREATED);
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
        Server realServer = new Server();

        addConnector(realServer);

        File repositoryDirectory = getRepositoryDirectory();
        FileTestUtils.deleteDirectory(repositoryDirectory.toPath());
        repositoryDirectory.mkdirs();

        PutHandler putHandler = new PutHandler(repositoryDirectory);

        realServer.setHandler(putHandler);

        realServer.start();

        Server redirectServer = new Server();

        addConnector(redirectServer);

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
                new RedirectHandler("See Other", HttpServletResponse.SC_SEE_OTHER, redirectUrl, repositoryDirectory);

        redirectServer.setHandler(redirectHandler);

        redirectServer.start();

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
            realServer.stop();
            redirectServer.stop();
        }
    }

    @Test
    public void testRedirectPutFileRelativeUrl() throws Exception {
        Server realServer = new Server();
        addConnector(realServer);
        File repositoryDirectory = getRepositoryDirectory();
        FileTestUtils.deleteDirectory(repositoryDirectory.toPath());
        repositoryDirectory.mkdirs();

        PutHandler putHandler = new PutHandler(repositoryDirectory);

        realServer.setHandler(putHandler);

        realServer.start();

        Server redirectServer = new Server();

        addConnector(redirectServer);

        RedirectHandler redirectHandler = new RedirectHandler(
                "See Other", HttpServletResponse.SC_SEE_OTHER, "/redirectRequest/foo", repositoryDirectory);

        redirectServer.setHandler(redirectHandler);

        redirectServer.start();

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
            realServer.stop();
            redirectServer.stop();
        }
    }

    @Test
    public void testRedirectPutFailureNonRepeatableStream() throws Exception {
        File repositoryDirectory = getRepositoryDirectory();
        FileTestUtils.deleteDirectory(repositoryDirectory.toPath());
        repositoryDirectory.mkdirs();

        Server redirectServer = new Server();

        addConnector(redirectServer);

        RedirectHandler redirectHandler =
                new RedirectHandler("See Other", HttpServletResponse.SC_SEE_OTHER, "/redirectRequest/foo", null);

        redirectServer.setHandler(redirectHandler);

        redirectServer.start();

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
            redirectServer.stop();
        }
    }

    /**
     *
     */
    @SuppressWarnings("checkstyle:visibilitymodifier")
    public static class RedirectHandler extends AbstractHandler {
        String reason;

        int retCode;

        String redirectUrl;

        File repositoryDirectory;

        public List<HandlerRequestResponse> handlerRequestResponses = new ArrayList<>();

        RedirectHandler(String reason, int retCode, String redirectUrl, File repositoryDirectory) {
            this.reason = reason;
            this.retCode = retCode;
            this.redirectUrl = redirectUrl;
            this.repositoryDirectory = repositoryDirectory;
        }

        public void handle(String target, Request baseRequest, HttpServletRequest request, HttpServletResponse response)
                throws IOException, ServletException {
            if (request.getRequestURI().contains("redirectRequest")) {
                PutHandler putHandler = new PutHandler(this.repositoryDirectory);
                putHandler.handle(target, baseRequest, request, response);
                handlerRequestResponses.add(
                        new HandlerRequestResponse(request.getMethod(), response.getStatus(), request.getRequestURI()));
                return;
            }
            response.setStatus(this.retCode);
            response.setHeader("Location", this.redirectUrl + request.getRequestURI());
            baseRequest.setHandled(true);

            handlerRequestResponses.add(
                    new HandlerRequestResponse(request.getMethod(), response.getStatus(), request.getRequestURI()));
        }
    }

    private void runTestProxiedRequest(ProxyInfo proxyInfo, TestHeaderHandler handler) throws Exception {
        // what an UGLY hack!
        // but apparently jetty needs some time to free up resources
        // <5s: broken test :(
        Thread.sleep(5001L);

        Server proxyServer = new Server();
        ServerConnector serverConnector =
                new ServerConnector(proxyServer, new HttpConnectionFactory(new HttpConfiguration()));
        serverConnector.setHost("localhost");
        proxyServer.addConnector(serverConnector);
        proxyServer.setHandler(handler);

        proxyServer.start();

        proxyInfo.setPort(getLocalPort(proxyServer));

        System.out.println("start proxy on host/port " + proxyInfo.getHost() + "/" + proxyInfo.getPort()
                + " with non proxyHosts " + proxyInfo.getNonProxyHosts());

        while (!proxyServer.isRunning() || !proxyServer.isStarted()) {
            Thread.sleep(10);
        }

        try {
            StreamingWagon wagon = (StreamingWagon) getWagon();

            Repository testRepository = new Repository("id", "http://www.example.com/");

            String localRepositoryPath = FileTestUtils.getTestOutputDir().toString();
            File sourceFile = new File(localRepositoryPath, "test-proxied-resource");
            Files.write(sourceFile.toPath().toAbsolutePath(), "content".getBytes(StandardCharsets.UTF_8));

            wagon.connect(testRepository, proxyInfo);

            try {
                wagon.getToStream("test-proxied-resource", new ByteArrayOutputStream());

                assertTrue(handler.headers.containsKey("Proxy-Connection"));
            } finally {
                System.setProperty("http.proxyHost", "");
                System.setProperty("http.proxyPort", "");
                wagon.disconnect();
            }
        } finally {
            proxyServer.stop();
        }
    }

    private void runTestProxiedRequestWithProvider(ProxyInfoProvider proxyInfoProvider, TestHeaderHandler handler)
            throws Exception {
        // what an UGLY hack!
        // but apparently jetty needs some time to free up resources
        // <5s: broken test :(
        Thread.sleep(5001L);

        Server proxyServer = new Server();
        ServerConnector serverConnector =
                new ServerConnector(proxyServer, new HttpConnectionFactory(new HttpConfiguration()));
        serverConnector.setHost("localhost");
        proxyServer.addConnector(serverConnector);

        proxyServer.setHandler(handler);

        proxyServer.start();

        proxyInfoProvider.getProxyInfo(null).setPort(getLocalPort(proxyServer));

        System.out.println("start proxy on host/port "
                + proxyInfoProvider.getProxyInfo(null).getHost() + "/"
                + proxyInfoProvider.getProxyInfo(null).getPort() + " with non proxyHosts "
                + proxyInfoProvider.getProxyInfo(null).getNonProxyHosts());

        while (!proxyServer.isRunning() || !proxyServer.isStarted()) {
            Thread.sleep(10);
        }

        try {
            StreamingWagon wagon = (StreamingWagon) getWagon();

            Repository testRepository = new Repository("id", "http://www.example.com/");

            String localRepositoryPath = FileTestUtils.getTestOutputDir().toString();
            File sourceFile = new File(localRepositoryPath, "test-proxied-resource");
            Files.write(sourceFile.toPath().toAbsolutePath(), "content".getBytes(StandardCharsets.UTF_8));

            wagon.connect(testRepository, proxyInfoProvider);

            try {
                wagon.getToStream("test-proxied-resource", new ByteArrayOutputStream());

                assertTrue(handler.headers.containsKey("Proxy-Connection"));
            } finally {
                System.setProperty("http.proxyHost", "");
                System.setProperty("http.proxyPort", "");
                wagon.disconnect();
            }
        } finally {
            proxyServer.stop();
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
        Server server = createSecurityServer(localRepositoryPath);

        server.start();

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

            /*
             * We need to wait a bit for all Jetty workers/threads to complete their work. Otherwise,
             * we may suffer from race conditions where handlerRequestResponses list is not completely
             * populated and its premature iteration in testPreemptiveAuthenticationGet will lead to
             * a test failure.
             */
            Thread.sleep(2000L);

            TestSecurityHandler securityHandler = server.getChildHandlerByClass(TestSecurityHandler.class);
            testPreemptiveAuthenticationGet(securityHandler, supportPreemptiveAuthenticationGet());

        } finally {
            server.stop();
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
        Server server = createSecurityServer(localRepositoryPath);

        server.start();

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

            /*
             * We need to wait a bit for all Jetty workers/threads to complete their work. Otherwise,
             * we may suffer from race conditions where handlerRequestResponses list is not completely
             * populated and its premature iteration in testPreemptiveAuthenticationGet will lead to
             * a test failure.
             */
            Thread.sleep(2000L);

            TestSecurityHandler securityHandler = server.getChildHandlerByClass(TestSecurityHandler.class);
            testPreemptiveAuthenticationGet(securityHandler, supportPreemptiveAuthenticationGet());
        } finally {
            server.stop();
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
        Server server = createSecurityServer(localRepositoryPath);

        server.start();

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
            server.stop();
        }
    }

    private Server createSecurityServer(String localRepositoryPath) {
        Server server = new Server();

        SecurityHandler sh = createSecurityHandler();

        ServletContextHandler root =
                new ServletContextHandler(ServletContextHandler.SESSIONS | ServletContextHandler.SECURITY);
        root.setResourceBase(localRepositoryPath);
        root.setSecurityHandler(sh);
        ServletHolder servletHolder = new ServletHolder(new DefaultServlet());
        root.addServlet(servletHolder, "/*");

        server.setHandler(root);
        addConnector(server);
        return server;
    }

    private Server createStatusServer(int status) {
        Server server = new Server();
        StatusHandler handler = new StatusHandler();
        handler.setStatusToReturn(status);
        server.setHandler(handler);
        addConnector(server);
        return server;
    }

    private String writeTestFile(File parent, String child, String compressionType) throws IOException {
        File file = new File(parent, child);
        file.getParentFile().mkdirs();
        file.deleteOnExit();
        OutputStream out = new FileOutputStream(file);
        try {
            out.write(child.getBytes());
            // Pad uncompressed file so compressed.length() < uncompressed.length()
            // (Jetty 9.4 ResourceService only serves precompressed files if compressed size is smaller)
            for (int i = 0; i < 100; i++) {
                out.write(child.getBytes());
            }
        } finally {
            out.close();
        }

        String ext = "";
        if ("gzip".equals(compressionType)) {
            ext = ".gz";
        }
        if ("deflate".equals(compressionType)) {
            ext = ".deflate";
        }

        file = new File(parent, child + ext);
        file.deleteOnExit();
        String content;
        out = new FileOutputStream(file);
        if ("gzip".equals(compressionType)) {
            out = new GZIPOutputStream(out);
        }
        if ("deflate".equals(compressionType)) {
            out = new DeflaterOutputStream(out);
        }
        try {
            // write out different data than non-compressed file, so we can
            // assert the compressed version was returned
            content = file.getAbsolutePath();
            out.write(content.getBytes());
        } finally {
            out.close();
        }

        return content;
    }

    @Test
    public void testPutForbidden() throws Exception {
        try {
            runTestPut(HttpServletResponse.SC_FORBIDDEN);
            fail();
        } catch (AuthorizationException e) {
            assertTrue(true);
        }
    }

    @Test
    public void testPut404() throws Exception {
        try {
            runTestPut(HttpServletResponse.SC_NOT_FOUND);
            fail();
        } catch (ResourceDoesNotExistException e) {
            assertTrue(true);
        }
    }

    @Test
    public void testPut500() throws Exception {
        try {
            runTestPut(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
            fail();
        } catch (TransferFailedException e) {
            assertTrue(true);
        }
    }

    @Test
    public void testPut429() throws Exception {

        try {

            StreamingWagon wagon = (StreamingWagon) getWagon();
            Server server = new Server();
            final AtomicBoolean called = new AtomicBoolean();

            AbstractHandler handler = new AbstractHandler() {
                public void handle(
                        String target, Request baseRequest, HttpServletRequest request, HttpServletResponse response)
                        throws IOException, ServletException {
                    if (called.get()) {
                        response.setStatus(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
                        baseRequest.setHandled(true);
                    } else {
                        called.set(true);
                        response.setStatus(SC_TOO_MANY_REQUESTS);
                        baseRequest.setHandled(true);
                    }
                }
            };

            server.setHandler(handler);
            addConnector(server);
            server.start();

            wagon.connect(new Repository("id", getRepositoryUrl(server)));

            File tempFile = File.createTempFile("wagon", "tmp");
            tempFile.deleteOnExit();
            Files.write(tempFile.toPath().toAbsolutePath(), "content".getBytes(StandardCharsets.US_ASCII));

            try {
                wagon.put(tempFile, "resource");
                fail();
            } finally {
                wagon.disconnect();

                server.stop();

                tempFile.delete();
            }

        } catch (TransferFailedException e) {
            assertTrue(true);
        }
    }

    private void runTestPut(int status) throws Exception {
        StreamingWagon wagon = (StreamingWagon) getWagon();

        Server server = createStatusServer(status);
        server.start();

        wagon.connect(new Repository("id", getRepositoryUrl(server)));

        File tempFile = File.createTempFile("wagon", "tmp");
        tempFile.deleteOnExit();
        Files.write(tempFile.toPath().toAbsolutePath(), "content".getBytes(StandardCharsets.US_ASCII));

        String baseUrl = getRepositoryUrl(server);
        String resourceName = "resource";
        String serverReasonPhrase = HttpStatus.getCode(status).getMessage();

        try {
            wagon.put(tempFile, resourceName);
            fail();
        } catch (Exception e) {
            verifyWagonExceptionMessage(e, status, baseUrl + "/" + resourceName, serverReasonPhrase);
            throw e;
        } finally {
            wagon.disconnect();

            server.stop();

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
        Server server = new Server();

        TestSecurityHandler sh = createSecurityHandler();

        PutHandler putHandler = new PutHandler(new File(localRepositoryPath));

        sh.setHandler(putHandler);
        server.setHandler(sh);
        addConnector(server);
        server.start();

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
            server.stop();
        }
        assertEquals(putNumber, putHandler.putCallNumber);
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
        Server server = new Server();

        TestSecurityHandler sh = createSecurityHandler();

        PutHandler putHandler = new PutHandler(new File(localRepositoryPath));

        if (addSecurityHandler) {
            sh.setHandler(putHandler);
            server.setHandler(sh);
        } else {
            server.setHandler(putHandler);
        }
        addConnector(server);
        server.start();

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
            server.stop();
        }
        assertEquals(putNumber, putHandler.putCallNumber);
        if (addSecurityHandler) {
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
        testPreemptiveAuthentication(sh, preemptive, HttpServletResponse.SC_OK);
    }

    public void testPreemptiveAuthenticationPut(TestSecurityHandler sh, boolean preemptive) {
        testPreemptiveAuthentication(sh, preemptive, HttpServletResponse.SC_CREATED);
    }

    public void testPreemptiveAuthentication(TestSecurityHandler sh, boolean preemptive, int statusCode) {

        if (preemptive) {
            assertEquals(
                    1, sh.handlerRequestResponses.size(), "not 1 security handler use " + sh.handlerRequestResponses);
            assertEquals(statusCode, sh.handlerRequestResponses.get(0).responseCode);
        } else {
            assertEquals(
                    2, sh.handlerRequestResponses.size(), "not 2 security handler use " + sh.handlerRequestResponses);
            assertEquals(HttpServletResponse.SC_UNAUTHORIZED, sh.handlerRequestResponses.get(0).responseCode);
            assertEquals(statusCode, sh.handlerRequestResponses.get(1).responseCode);
        }
    }

    static class StatusHandler extends AbstractHandler {
        private int status;

        public void setStatusToReturn(int status) {
            this.status = status;
        }

        public void handle(String target, Request baseRequest, HttpServletRequest request, HttpServletResponse response)
                throws IOException, ServletException {
            if (status != 0) {
                response.setStatus(status);
                baseRequest.setHandled(true);
            }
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
    public static class PutHandler extends AbstractHandler {
        private final File resourceBase;

        public List<DeployedResource> deployedResources = new ArrayList<>();

        public int putCallNumber = 0;

        public List<HandlerRequestResponse> handlerRequestResponses = new ArrayList<>();

        public PutHandler(File repositoryDirectory) {
            this.resourceBase = repositoryDirectory;
        }

        public void handle(String target, Request baseRequest, HttpServletRequest request, HttpServletResponse response)
                throws IOException, ServletException {
            if (baseRequest.isHandled() || !"PUT".equals(baseRequest.getMethod())) {
                return;
            }

            baseRequest.setHandled(true);

            File file = new File(resourceBase, URLDecoder.decode(request.getPathInfo()));
            file.getParentFile().mkdirs();
            try (InputStream in = request.getInputStream();
                    OutputStream out = new FileOutputStream(file)) {
                IO.copy(in, out);
            }
            putCallNumber++;
            DeployedResource deployedResource = new DeployedResource();

            deployedResource.httpMethod = request.getMethod();
            deployedResource.requestUri = request.getRequestURI();
            deployedResource.transferEncoding = request.getHeader("Transfer-Encoding");
            deployedResource.contentLength = request.getHeader("Content-Length");
            deployedResources.add(deployedResource);

            response.setStatus(HttpServletResponse.SC_CREATED);

            handlerRequestResponses.add(new HandlerRequestResponse(
                    request.getMethod(), ((Response) response).getStatus(), request.getRequestURI()));
        }
    }

    private static class AuthorizingProxyHandler extends TestHeaderHandler {

        List<HandlerRequestResponse> handlerRequestResponses = new ArrayList<>();

        public void handle(String target, Request baseRequest, HttpServletRequest request, HttpServletResponse response)
                throws IOException, ServletException {
            System.out.println(" handle proxy request");
            if (request.getHeader("Proxy-Authorization") == null) {
                handlerRequestResponses.add(new HandlerRequestResponse(
                        request.getMethod(),
                        HttpServletResponse.SC_PROXY_AUTHENTICATION_REQUIRED,
                        request.getRequestURI()));
                response.setStatus(HttpServletResponse.SC_PROXY_AUTHENTICATION_REQUIRED);
                response.addHeader("Proxy-Authenticate", "Basic realm=\"Squid proxy-caching web server\"");

                baseRequest.setHandled(true);
                return;
            }
            handlerRequestResponses.add(new HandlerRequestResponse(
                    request.getMethod(), HttpServletResponse.SC_OK, request.getRequestURI()));
            super.handle(target, baseRequest, request, response);
        }
    }

    /**
     *
     */
    @SuppressWarnings("checkstyle:visibilitymodifier")
    private static class TestHeaderHandler extends AbstractHandler {
        public Map<String, String> headers = Collections.emptyMap();

        public List<HandlerRequestResponse> handlerRequestResponses = new ArrayList<>();

        TestHeaderHandler() {}

        public void handle(
                String target, Request baseRrequest, HttpServletRequest request, HttpServletResponse response)
                throws IOException, ServletException {
            headers = new HashMap<>();
            for (Enumeration<String> e = baseRrequest.getHeaderNames(); e.hasMoreElements(); ) {
                String name = e.nextElement();
                Enumeration headerValues = baseRrequest.getHeaders(name);
                // as per HTTP spec http://www.w3.org/Protocols/rfc2616/rfc2616-sec4.html
                // multiple values for the same header key are concatenated separated by comma
                // otherwise we wouldn't notice headers with same key added multiple times
                StringBuffer combinedHeaderValue = new StringBuffer();
                for (int i = 0; headerValues.hasMoreElements(); i++) {
                    if (i > 0) {
                        combinedHeaderValue.append(",");
                    }
                    combinedHeaderValue.append(headerValues.nextElement());
                }
                headers.put(name, combinedHeaderValue.toString());
            }

            response.setContentType("text/plain");
            response.setStatus(HttpServletResponse.SC_OK);
            response.getWriter().print("Hello, World!");

            handlerRequestResponses.add(new HandlerRequestResponse(
                    baseRrequest.getMethod(), ((Response) response).getStatus(), baseRrequest.getRequestURI()));

            baseRrequest.setHandled(true);
        }
    }

    protected TestSecurityHandler createSecurityHandler() {
        Constraint constraint = new Constraint();
        constraint.setName(Constraint.__BASIC_AUTH);
        constraint.setRoles(new String[] {"admin"});
        constraint.setAuthenticate(true);

        ConstraintMapping cm = new ConstraintMapping();
        cm.setConstraint(constraint);
        cm.setPathSpec("/*");

        TestSecurityHandler sh = new TestSecurityHandler();
        HashLoginService hashLoginService = new HashLoginService("MyRealm");
        UserStore userStore = new UserStore();
        userStore.addUser("user", new Password("secret"), new String[] {"admin"});
        hashLoginService.setUserStore(userStore);
        sh.setLoginService(hashLoginService);
        sh.setConstraintMappings(new ConstraintMapping[] {cm});
        sh.setAuthenticator(new BasicAuthenticator());
        return sh;
    }

    /**
     *
     */
    @SuppressWarnings("checkstyle:visibilitymodifier")
    public static class TestSecurityHandler extends ConstraintSecurityHandler {

        public List<HandlerRequestResponse> handlerRequestResponses = new ArrayList<>();

        @Override
        public void handle(String target, Request baseRequest, HttpServletRequest request, HttpServletResponse response)
                throws IOException, ServletException {
            String method = request.getMethod();
            super.handle(target, baseRequest, request, response);

            handlerRequestResponses.add(
                    new HandlerRequestResponse(method, ((Response) response).getStatus(), request.getRequestURI()));
        }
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
                case HttpServletResponse.SC_NOT_FOUND:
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

                case HttpServletResponse.SC_UNAUTHORIZED:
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

                case HttpServletResponse.SC_PROXY_AUTHENTICATION_REQUIRED:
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

                case HttpServletResponse.SC_FORBIDDEN:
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
                            forStatusCode >= HttpServletResponse.SC_BAD_REQUEST,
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
