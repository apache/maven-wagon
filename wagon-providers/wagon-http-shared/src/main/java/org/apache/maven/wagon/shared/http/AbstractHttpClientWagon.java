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
package org.apache.maven.wagon.shared.http;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;

import java.io.Closeable;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.Buffer;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.ReadableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import org.apache.hc.client5.http.HttpRequestRetryStrategy;
import org.apache.hc.client5.http.RequestRetryStrategy;
import org.apache.hc.client5.http.auth.AuthCache;
import org.apache.hc.client5.http.auth.AuthSchemeFactory;
import org.apache.hc.client5.http.auth.AuthScope;
import org.apache.hc.client5.http.auth.Credentials;
import org.apache.hc.client5.http.auth.CredentialsStore;
import org.apache.hc.client5.http.auth.NTCredentials;
import org.apache.hc.client5.http.auth.StandardAuthScheme;
import org.apache.hc.client5.http.auth.UsernamePasswordCredentials;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.classic.methods.HttpHead;
import org.apache.hc.client5.http.classic.methods.HttpPut;
import org.apache.hc.client5.http.classic.methods.HttpUriRequest;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.cookie.BasicCookieStore;
import org.apache.hc.client5.http.cookie.CookieStore;
import org.apache.hc.client5.http.cookie.StandardCookieSpec;
import org.apache.hc.client5.http.impl.ChainElement;
import org.apache.hc.client5.http.impl.auth.BasicAuthCache;
import org.apache.hc.client5.http.impl.auth.BasicCredentialsProvider;
import org.apache.hc.client5.http.impl.auth.BasicScheme;
import org.apache.hc.client5.http.impl.auth.BasicSchemeFactory;
import org.apache.hc.client5.http.impl.auth.DigestSchemeFactory;
import org.apache.hc.client5.http.impl.auth.NTLMSchemeFactory;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.CloseableHttpResponse;
import org.apache.hc.client5.http.impl.classic.HttpClientBuilder;
import org.apache.hc.client5.http.impl.classic.HttpRequestRetryExec;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManager;
import org.apache.hc.client5.http.io.HttpClientConnectionManager;
import org.apache.hc.client5.http.protocol.HttpClientContext;
import org.apache.hc.client5.http.routing.HttpRoutePlanner;
import org.apache.hc.client5.http.socket.ConnectionSocketFactory;
import org.apache.hc.client5.http.socket.PlainConnectionSocketFactory;
import org.apache.hc.client5.http.ssl.DefaultHostnameVerifier;
import org.apache.hc.client5.http.ssl.NoopHostnameVerifier;
import org.apache.hc.client5.http.ssl.SSLConnectionSocketFactory;
import org.apache.hc.client5.http.utils.DateUtils;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.HttpEntity;
import org.apache.hc.core5.http.HttpException;
import org.apache.hc.core5.http.HttpHeaders;
import org.apache.hc.core5.http.HttpHost;
import org.apache.hc.core5.http.HttpStatus;
import org.apache.hc.core5.http.config.Registry;
import org.apache.hc.core5.http.config.RegistryBuilder;
import org.apache.hc.core5.http.io.entity.AbstractHttpEntity;
import org.apache.hc.core5.http.io.entity.EntityUtils;
import org.apache.hc.core5.http.message.BasicHeader;
import org.apache.hc.core5.ssl.SSLContextBuilder;
import org.apache.hc.core5.ssl.SSLInitializationException;
import org.apache.hc.core5.util.TimeValue;
import org.apache.maven.wagon.InputData;
import org.apache.maven.wagon.OutputData;
import org.apache.maven.wagon.PathUtils;
import org.apache.maven.wagon.ResourceDoesNotExistException;
import org.apache.maven.wagon.StreamWagon;
import org.apache.maven.wagon.TransferFailedException;
import org.apache.maven.wagon.Wagon;
import org.apache.maven.wagon.WagonConstants;
import org.apache.maven.wagon.authorization.AuthorizationException;
import org.apache.maven.wagon.events.TransferEvent;
import org.apache.maven.wagon.proxy.ProxyInfo;
import org.apache.maven.wagon.repository.Repository;
import org.apache.maven.wagon.resource.Resource;
import org.slf4j.LoggerFactory;

import static org.apache.maven.wagon.shared.http.HttpMessageUtils.formatAuthorizationMessage;
import static org.apache.maven.wagon.shared.http.HttpMessageUtils.formatResourceDoesNotExistMessage;
import static org.apache.maven.wagon.shared.http.HttpMessageUtils.formatTransferDebugMessage;
import static org.apache.maven.wagon.shared.http.HttpMessageUtils.formatTransferFailedMessage;

/**
 * @author <a href="michal.maczka@dimatics.com">Michal Maczka</a>
 * @author <a href="mailto:james@atlassian.com">James William Dumay</a>
 */
public abstract class AbstractHttpClientWagon extends StreamWagon {
    private boolean isPutExpectContinueEnabled() {
        if (httpConfiguration == null) {
            return true;
        }
        HttpMethodConfiguration config = httpConfiguration.getMethodConfiguration(new HttpPut("/"));
        if (config == null || config.getParams() == null) {
            return true;
        }
        String value = ConfigurationUtils.getParam(config.getParams(), "http.protocol.expect-continue");
        return value == null || Boolean.parseBoolean(value);
    }

    final class WagonHttpEntity extends AbstractHttpEntity {
        private final Resource resource;

        private final Wagon wagon;

        private InputStream stream;

        private File source;

        private Path bufferedStream;

        private long length = -1;

        private boolean repeatable;

        private boolean sentProgress;

        private WagonHttpEntity(final InputStream stream, final Resource resource, final Wagon wagon, final File source)
                throws TransferFailedException {
            super((org.apache.hc.core5.http.ContentType) null, null, false);
            if (source != null) {
                this.source = source;
                this.repeatable = true;
            } else if (isPutExpectContinueEnabled()) {
                // With Expect: 100-continue the server may answer before the body is sent.
                // HttpClient 5 only replays a repeatable entity on a redirect/401, so buffer
                // the stream to preserve Wagon 4.x behaviour in that case. When expect-continue
                // is disabled the old Wagon could not replay either, and the TCK expects failure.
                try {
                    Path buffer = Files.createTempFile("wagon-http-put-", ".tmp");
                    try {
                        // Files.copy would replace the file by one without the permissions of a temporary file
                        try (OutputStream output = Files.newOutputStream(buffer)) {
                            byte[] bytes = new byte[8192];
                            long remaining = resource.getContentLength();
                            while (remaining != 0) {
                                int limit = remaining < 0 ? bytes.length : (int) Math.min(bytes.length, remaining);
                                int count = stream.read(bytes, 0, limit);
                                if (count < 0) {
                                    if (remaining > 0) {
                                        throw new EOFException("Missing " + remaining + " bytes of HTTP PUT body");
                                    }
                                    break;
                                }
                                output.write(bytes, 0, count);
                                if (remaining > 0) {
                                    remaining -= count;
                                }
                            }
                        }
                    } catch (IOException | RuntimeException e) {
                        Files.delete(buffer);
                        throw e;
                    }
                    this.bufferedStream = buffer;
                    this.source = buffer.toFile();
                    this.repeatable = true;
                } catch (IOException e) {
                    throw new TransferFailedException("Cannot buffer stream for HTTP PUT", e);
                }
            } else {
                this.stream = stream;
                this.repeatable = false;
            }
            this.resource = resource;
            this.length = resource == null ? -1 : resource.getContentLength();

            this.wagon = wagon;
        }

        public Resource getResource() {
            return resource;
        }

        public Wagon getWagon() {
            return wagon;
        }

        public InputStream getContent() throws IOException, IllegalStateException {
            if (this.source != null) {
                return new FileInputStream(this.source);
            }
            return stream;
        }

        public File getSource() {
            return source;
        }

        public long getContentLength() {
            return length;
        }

        public boolean isRepeatable() {
            return repeatable;
        }

        @Override
        public void close() throws IOException {
            deleteBuffer();
            if (stream != null) {
                stream.close();
            }
        }

        private void deleteBuffer() throws IOException {
            if (bufferedStream != null) {
                Files.deleteIfExists(bufferedStream);
                bufferedStream = null;
            }
        }

        void resetProgress() {
            sentProgress = false;
        }

        public void writeTo(final OutputStream output) throws IOException {
            if (output == null) {
                throw new NullPointerException("output cannot be null");
            }
            // HttpClient can replay a body without returning to put() between attempts.
            if (sentProgress) {
                firePutStarted(resource, bufferedStream == null ? source : null);
                resetProgress();
            }
            TransferEvent transferEvent =
                    new TransferEvent(wagon, resource, TransferEvent.TRANSFER_PROGRESS, TransferEvent.REQUEST_PUT);
            transferEvent.setTimestamp(System.currentTimeMillis());

            try (ReadableByteChannel input = (this.source != null)
                    ? new RandomAccessFile(this.source, "r").getChannel()
                    : Channels.newChannel(stream)) {
                ByteBuffer buffer = ByteBuffer.allocate(getBufferCapacityForTransfer(this.length));
                int halfBufferCapacity = buffer.capacity() / 2;

                long remaining = this.length < 0L ? Long.MAX_VALUE : this.length;
                while (remaining > 0L) {
                    // Do not read past the declared length: the stream can block or fail there.
                    ((Buffer) buffer).limit((int) Math.min(buffer.capacity(), remaining));
                    int read = input.read(buffer);
                    if (read == -1) {
                        if (this.length >= 0L) {
                            throw new EOFException("Missing " + (remaining - ((Buffer) buffer).position())
                                    + " bytes of HTTP PUT body");
                        }
                        // EOF, but some data has not been written yet.
                        if (((Buffer) buffer).position() != 0) {
                            ((Buffer) buffer).flip();
                            sentProgress = true;
                            fireTransferProgress(transferEvent, buffer.array(), ((Buffer) buffer).limit());
                            output.write(buffer.array(), 0, ((Buffer) buffer).limit());
                            ((Buffer) buffer).clear();
                        }

                        break;
                    }

                    // Prevent minichunking/fragmentation: when less than half the buffer is utilized,
                    // read some more bytes before writing and firing progress.
                    if (((Buffer) buffer).position() < Math.min(halfBufferCapacity, remaining)) {
                        continue;
                    }

                    ((Buffer) buffer).flip();
                    sentProgress = true;
                    fireTransferProgress(transferEvent, buffer.array(), ((Buffer) buffer).limit());
                    output.write(buffer.array(), 0, ((Buffer) buffer).limit());
                    remaining -= ((Buffer) buffer).limit();
                    ((Buffer) buffer).clear();
                }
                output.flush();
            }
        }

        public boolean isStreaming() {
            return true;
        }
    }

    /**
     * use http(s) connection pool mechanism.
     * <b>enabled by default</b>
     */
    private static boolean persistentPool = Boolean.valueOf(System.getProperty("maven.wagon.http.pool", "true"));

    /**
     * skip failure on certificate validity checks.
     * <b>disabled by default</b>
     */
    private static final boolean SSL_INSECURE =
            Boolean.valueOf(System.getProperty("maven.wagon.http.ssl.insecure", "false"));

    /**
     * if using sslInsecure, certificate date issues will be ignored
     * <b>disabled by default</b>
     */
    private static final boolean IGNORE_SSL_VALIDITY_DATES =
            Boolean.valueOf(System.getProperty("maven.wagon.http.ssl.ignore.validity.dates", "false"));

    /**
     * If enabled, ssl hostname verifier does not check hostname. Disable this will use a browser compat hostname
     * verifier <b>disabled by default</b>
     */
    private static final boolean SSL_ALLOW_ALL =
            Boolean.valueOf(System.getProperty("maven.wagon.http.ssl.allowall", "false"));

    /**
     * Maximum concurrent connections per distinct route.
     * <b>20 by default</b>
     */
    private static final int MAX_CONN_PER_ROUTE =
            Integer.parseInt(System.getProperty("maven.wagon.httpconnectionManager.maxPerRoute", "20"));

    /**
     * Maximum concurrent connections in total.
     * <b>40 by default</b>
     */
    private static final int MAX_CONN_TOTAL =
            Integer.parseInt(System.getProperty("maven.wagon.httpconnectionManager.maxTotal", "40"));

    /**
     * Time to live in seconds for an HTTP connection. After that time, the connection will be dropped.
     * Intermediates tend to drop connections after some idle period. Set to -1 to maintain connections
     * indefinitely. This value defaults to 300 seconds.
     *
     * @since 3.2
     */
    private static final long CONN_TTL = Long.getLong("maven.wagon.httpconnectionManager.ttlSeconds", 300L);

    /**
     * Internal connection manager
     */
    private static HttpClientConnectionManager httpClientConnectionManager = createConnManager();

    /**
     * See RFC6585
     */
    protected static final int SC_TOO_MANY_REQUESTS = 429;

    /**
     * For exponential backoff.
     */

    /**
     * Initial seconds to back off when a HTTP 429 received.
     * Subsequent 429 responses result in exponental backoff.
     * <b>5 by default</b>
     *
     * @since 2.7
     */
    private int initialBackoffSeconds =
            Integer.parseInt(System.getProperty("maven.wagon.httpconnectionManager.backoffSeconds", "5"));

    /**
     * The maximum amount of time we want to back off in the case of
     * repeated HTTP 429 response codes.
     *
     * @since 2.7
     */
    private static final int MAX_BACKOFF_WAIT_SECONDS =
            Integer.parseInt(System.getProperty("maven.wagon.httpconnectionManager.maxBackoffSeconds", "180"));

    protected int backoff(int wait, String url) throws InterruptedException, TransferFailedException {
        if (!HttpBackoff.canBackoff(wait, getMaxBackoffWaitSeconds(), SERVICE_UNAVAILABLE_RETRY_STRATEGY_CLASS)) {
            throw new TransferFailedException(
                    formatTransferFailedMessage(url, SC_TOO_MANY_REQUESTS, null, getProxyInfo()));
        }
        TimeUnit.SECONDS.sleep(wait);
        return wait * 2;
    }

    @SuppressWarnings("checkstyle:linelength")
    private static PoolingHttpClientConnectionManager createConnManager() {

        String sslProtocolsStr = System.getProperty("https.protocols");
        String cipherSuitesStr = System.getProperty("https.cipherSuites");
        String[] sslProtocols = sslProtocolsStr != null ? sslProtocolsStr.split(" *, *") : null;
        String[] cipherSuites = cipherSuitesStr != null ? cipherSuitesStr.split(" *, *") : null;

        SSLConnectionSocketFactory sslConnectionSocketFactory;
        if (SSL_INSECURE) {
            try {
                SSLContext sslContext = SSLContextBuilder.create()
                        .loadTrustMaterial(null, new RelaxedTrustStrategy(IGNORE_SSL_VALIDITY_DATES))
                        .build();
                sslConnectionSocketFactory = new SSLConnectionSocketFactory(
                        sslContext,
                        sslProtocols,
                        cipherSuites,
                        SSL_ALLOW_ALL ? NoopHostnameVerifier.INSTANCE : new DefaultHostnameVerifier());
            } catch (Exception ex) {
                throw new SSLInitializationException(ex.getMessage(), ex);
            }
        } else {
            sslConnectionSocketFactory = new SSLConnectionSocketFactory(
                    HttpsURLConnection.getDefaultSSLSocketFactory(),
                    sslProtocols,
                    cipherSuites,
                    new DefaultHostnameVerifier());
        }

        Registry<ConnectionSocketFactory> registry = RegistryBuilder.<ConnectionSocketFactory>create()
                .register("http", PlainConnectionSocketFactory.INSTANCE)
                .register("https", sslConnectionSocketFactory)
                .build();

        PoolingHttpClientConnectionManager connManager =
                new PoolingHttpClientConnectionManager(registry, null, null, TimeValue.ofSeconds(CONN_TTL));
        if (persistentPool) {
            connManager.setDefaultMaxPerRoute(MAX_CONN_PER_ROUTE);
            connManager.setMaxTotal(MAX_CONN_TOTAL);
        } else {
            connManager.setMaxTotal(1);
        }
        return connManager;
    }

    /**
     * The type of the retry handler, defaults to {@code standard}.
     * Values can be {@link default DefaultHttpRequestRetryHandler},
     * or {@link standard StandardHttpRequestRetryHandler},
     * or a fully qualified name class with a no-arg.
     *
     * @since 3.2
     */
    private static final String RETRY_HANDLER_CLASS =
            System.getProperty("maven.wagon.http.retryHandler.class", "standard");

    /**
     * Whether or not methods that have successfully sent their request will be retried,
     * defaults to {@code false}.
     * Note: only used for default and standard retry handlers.
     *
     * @since 3.2
     */
    private static final boolean RETRY_HANDLER_REQUEST_SENT_ENABLED =
            Boolean.getBoolean("maven.wagon.http.retryHandler.requestSentEnabled");

    /**
     * Number of retries for the retry handler, defaults to 3.
     * Note: only used for default and standard retry handlers.
     *
     * @since 3.2
     */
    private static final int RETRY_HANDLER_COUNT = Integer.getInteger("maven.wagon.http.retryHandler.count", 3);

    /**
     * Comma-separated list of non-retryable exception classes.
     * Note: only used for default retry handler.
     *
     * @since 3.2
     */
    private static final String RETRY_HANDLER_EXCEPTIONS =
            System.getProperty("maven.wagon.http.retryHandler.nonRetryableClasses");

    /**
     * The type of the serviceUnavailableRetryStrategy, defaults to {@code none}. {@code default} retries the status
     * 503, {@code standard} retries 408, 429, 500, 502, 503 and 504.
     */
    private static final String SERVICE_UNAVAILABLE_RETRY_STRATEGY_CLASS =
            System.getProperty("maven.wagon.http.serviceUnavailableRetryStrategy.class", "none");

    /**
     * Interval in milliseconds between retries when using a serviceUnavailableRetryStrategy.
     * <b>1000 by default</b>
     */
    private static final int SERVICE_UNAVAILABLE_RETRY_STRATEGY_RETRY_INTERVAL =
            Integer.getInteger("maven.wagon.http.serviceUnavailableRetryStrategy.retryInterval", 1000);

    /**
     * Maximum number of retries when using a serviceUnavailableRetryStrategy.
     * <b>5 by default</b>
     */
    private static final int SERVICE_UNAVAILABLE_RETRY_STRATEGY_MAX_RETRIES =
            Integer.getInteger("maven.wagon.http.serviceUnavailableRetryStrategy.maxRetries", 5);

    private static HttpRequestRetryStrategy createRetryHandler() {
        switch (RETRY_HANDLER_CLASS) {
            case "default":
                return new WagonRetryStrategy(
                        RETRY_HANDLER_COUNT,
                        RETRY_HANDLER_EXCEPTIONS == null || RETRY_HANDLER_EXCEPTIONS.isEmpty()
                                ? WagonRetryStrategy.NON_RETRYABLE_EXCEPTIONS
                                : getNonRetryableExceptions(),
                        false,
                        RETRY_HANDLER_REQUEST_SENT_ENABLED);
            case "standard":
                return new WagonRetryStrategy(
                        RETRY_HANDLER_COUNT,
                        WagonRetryStrategy.NON_RETRYABLE_EXCEPTIONS,
                        true,
                        RETRY_HANDLER_REQUEST_SENT_ENABLED);
            default:
                try {
                    final ClassLoader classLoader = AbstractHttpClientWagon.class.getClassLoader();
                    return HttpRequestRetryStrategy.class.cast(classLoader
                            .loadClass(RETRY_HANDLER_CLASS)
                            .getConstructor()
                            .newInstance());
                } catch (final Exception e) {
                    throw new IllegalArgumentException(e);
                }
        }
    }

    private static RequestRetryStrategy createStatusRetryStrategy() {
        return new WagonStatusRetryStrategy(
                getRetryableStatuses(),
                SERVICE_UNAVAILABLE_RETRY_STRATEGY_MAX_RETRIES,
                TimeValue.ofMilliseconds(SERVICE_UNAVAILABLE_RETRY_STRATEGY_RETRY_INTERVAL));
    }

    private static Collection<Integer> getRetryableStatuses() {
        switch (SERVICE_UNAVAILABLE_RETRY_STRATEGY_CLASS) {
            case "none":
                return Collections.emptyList();
            case "default":
                return WagonStatusRetryStrategy.DEFAULT_STATUSES;
            case "standard":
                return WagonStatusRetryStrategy.STANDARD_STATUSES;
            default:
                LoggerFactory.getLogger(AbstractHttpClientWagon.class)
                        .warn(
                                "System property maven.wagon.http.serviceUnavailableRetryStrategy.class={} is ignored: "
                                        + "HttpClient 5 has no such interface, name a HttpRequestRetryStrategy in "
                                        + "maven.wagon.http.retryHandler.class instead",
                                SERVICE_UNAVAILABLE_RETRY_STRATEGY_CLASS);
                return Collections.emptyList();
        }
    }

    private static Registry<AuthSchemeFactory> createAuthSchemeRegistry() {
        return RegistryBuilder.<AuthSchemeFactory>create()
                .register(StandardAuthScheme.BASIC, new BasicSchemeFactory())
                .register(StandardAuthScheme.DIGEST, new DigestSchemeFactory())
                .register(StandardAuthScheme.NTLM, new NTLMSchemeFactory())
                .build();
    }

    private static Collection<Class<? extends IOException>> getNonRetryableExceptions() {
        final List<Class<? extends IOException>> exceptions = new ArrayList<>();
        final ClassLoader loader = AbstractHttpClientWagon.class.getClassLoader();
        for (final String ex : RETRY_HANDLER_EXCEPTIONS.split(",")) {
            try {
                exceptions.add((Class<? extends IOException>) loader.loadClass(ex));
            } catch (final ClassNotFoundException e) {
                throw new IllegalArgumentException(e);
            }
        }
        return exceptions;
    }

    private static CloseableHttpClient httpClient = createClient();

    private static CloseableHttpClient createClient() {
        // redirects need the same proxy and local address as the first request
        HttpRoutePlanner routePlanner = new WagonRoutePlanner();
        return HttpClientBuilder.create() //
                .useSystemProperties() //
                .disableConnectionState() //
                .setConnectionManager(httpClientConnectionManager) //
                .setRequestExecutor(new WagonRequestExecutor())
                .setRetryStrategy(createRetryHandler())
                .addExecInterceptorBefore(
                        ChainElement.RETRY.name(),
                        "STATUS_RETRY",
                        new HttpRequestRetryExec(createStatusRetryStrategy()))
                .setDefaultAuthSchemeRegistry(createAuthSchemeRegistry())
                .setRoutePlanner(routePlanner)
                .replaceExecInterceptor("REDIRECT", new WagonRedirectExec(routePlanner, new WagonRedirectStrategy()))
                .addRequestInterceptorLast(new OriginScopedHeadersInterceptor())
                .build();
    }

    private CredentialsStore credentialsProvider;

    private AuthCache authCache;

    private CookieStore cookieStore;

    private Closeable closeable;

    /**
     * @deprecated Use httpConfiguration instead.
     */
    private Properties httpHeaders;

    /**
     * @since 1.0-beta-6
     */
    private HttpConfiguration httpConfiguration;

    /**
     * Basic auth scope overrides
     * @since 2.8
     */
    private BasicAuthScope basicAuth;

    /**
     * Proxy basic auth scope overrides
     * @since 2.8
     */
    private BasicAuthScope proxyAuth;

    public void openConnectionInternal() {
        repository.setUrl(getURL(repository));

        credentialsProvider = new BasicCredentialsProvider();
        authCache = new BasicAuthCache();
        // the client is shared by all wagons and has a cookie store of its own
        cookieStore = new BasicCookieStore();

        if (authenticationInfo != null) {

            String username = authenticationInfo.getUserName();
            String password = authenticationInfo.getPassword();

            if ((username != null && !username.isEmpty()) && (password != null && !password.isEmpty())) {
                Credentials creds = new UsernamePasswordCredentials(username, password.toCharArray());

                String host = getRepository().getHost();
                int port = getRepository().getPort();
                if (port == WagonConstants.UNKNOWN_PORT) {
                    // use the default port of the protocol
                    if ("http".equalsIgnoreCase(getRepository().getProtocol())) {
                        port = 80;
                        // a repository may redirect to TLS on the same host and ask for the credentials there
                        credentialsProvider.setCredentials(getBasicAuthScope().getScope(host, 443), creds);
                    } else if ("https".equalsIgnoreCase(getRepository().getProtocol())) {
                        port = 443;
                    }
                }
                credentialsProvider.setCredentials(getBasicAuthScope().getScope(host, port), creds);
            }
        }

        ProxyInfo proxyInfo =
                getProxyInfo(getRepository().getProtocol(), getRepository().getHost());
        if (proxyInfo != null) {
            String proxyUsername = proxyInfo.getUserName();
            String proxyPassword = proxyInfo.getPassword();
            String proxyHost = proxyInfo.getHost();
            String proxyNtlmHost = proxyInfo.getNtlmHost();
            String proxyNtlmDomain = proxyInfo.getNtlmDomain();
            if (proxyHost != null) {
                if (proxyUsername != null && proxyPassword != null) {
                    Credentials creds;
                    if (proxyNtlmHost != null || proxyNtlmDomain != null) {
                        creds = new NTCredentials(
                                proxyUsername, proxyPassword.toCharArray(), proxyNtlmHost, proxyNtlmDomain);
                    } else {
                        creds = new UsernamePasswordCredentials(proxyUsername, proxyPassword.toCharArray());
                    }

                    AuthScope proxyScope = getProxyBasicAuthScope().getScope(proxyHost, proxyInfo.getPort());
                    credentialsProvider.setCredentials(proxyScope, creds);
                }
            }
        }
    }

    public void closeConnection() {
        if (!persistentPool) {
            ((org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManager) httpClientConnectionManager)
                    .closeIdle(TimeValue.ofMilliseconds(0));
        }

        if (authCache != null) {
            authCache.clear();
            authCache = null;
        }

        if (credentialsProvider != null) {
            credentialsProvider.clear();
            credentialsProvider = null;
        }
    }

    public static CloseableHttpClient getHttpClient() {
        return httpClient;
    }

    public static void setPersistentPool(boolean persistent) {
        persistentPool = persistent;
    }

    public static void setPoolingHttpClientConnectionManager(
            PoolingHttpClientConnectionManager poolingHttpClientConnectionManager) {
        httpClientConnectionManager = poolingHttpClientConnectionManager;
        httpClient = createClient();
    }

    public void put(File source, String resourceName)
            throws TransferFailedException, ResourceDoesNotExistException, AuthorizationException {
        Resource resource = new Resource(resourceName);

        firePutInitiated(resource, source);

        resource.setContentLength(source.length());

        resource.setLastModified(source.lastModified());

        put(null, resource, source);
    }

    public void putFromStream(final InputStream stream, String destination, long contentLength, long lastModified)
            throws TransferFailedException, ResourceDoesNotExistException, AuthorizationException {
        Resource resource = new Resource(destination);

        firePutInitiated(resource, null);

        resource.setContentLength(contentLength);

        resource.setLastModified(lastModified);

        put(stream, resource, null);
    }

    private void put(final InputStream stream, Resource resource, File source)
            throws TransferFailedException, AuthorizationException, ResourceDoesNotExistException {
        WagonHttpEntity entity = new WagonHttpEntity(stream, resource, this, source);
        try {
            put(resource, source, entity);
        } finally {
            try {
                entity.deleteBuffer();
            } catch (IOException e) {
                fireTransferDebug("Cannot delete the buffer of " + resource.getName() + ": " + e);
            }
        }
    }

    private void put(Resource resource, File source, WagonHttpEntity httpEntity)
            throws TransferFailedException, AuthorizationException, ResourceDoesNotExistException {
        put(resource, source, httpEntity, buildUrl(resource));
    }

    /**
     * Builds a complete URL string from the repository URL and the relative path of the resource passed.
     *
     * @param resource the resource to extract the relative path from.
     * @return the complete URL
     */
    private String buildUrl(Resource resource) {
        return buildUrl(resource.getName());
    }

    /**
     * Builds a complete URL string from the repository URL and the relative path of the resource passed.
     *
     * @param resourceName the resourcerelative path
     * @return the complete URL
     */
    private String buildUrl(String resourceName) {
        return EncodingUtil.encodeURLToString(getRepository().getUrl(), resourceName);
    }

    private void put(Resource resource, File source, WagonHttpEntity httpEntity, String url)
            throws TransferFailedException, AuthorizationException, ResourceDoesNotExistException {
        put(getInitialBackoffSeconds(), resource, source, httpEntity, url);
    }

    private void put(int wait, Resource resource, File source, WagonHttpEntity httpEntity, String url)
            throws TransferFailedException, AuthorizationException, ResourceDoesNotExistException {

        // Parent directories need to be created before posting
        try {
            mkdirs(PathUtils.dirname(resource.getName()));
        } catch (HttpException he) {
            fireTransferError(resource, he, TransferEvent.REQUEST_PUT);
        } catch (IOException e) {
            fireTransferError(resource, e, TransferEvent.REQUEST_PUT);
        }

        HttpPut putMethod = new HttpPut(url);

        httpEntity.resetProgress();
        firePutStarted(resource, source);

        try {
            putMethod.setEntity(httpEntity);

            CloseableHttpResponse response = execute(putMethod);
            try {
                fireTransferDebug(formatTransferDebugMessage(
                        url, response.getCode(), response.getReasonPhrase(), getProxyInfo()));
                int statusCode = response.getCode();

                // Check that we didn't run out of retries.
                switch (statusCode) {
                    // Success Codes
                    case HttpStatus.SC_OK: // 200
                    case HttpStatus.SC_CREATED: // 201
                    case HttpStatus.SC_ACCEPTED: // 202
                    case HttpStatus.SC_NO_CONTENT: // 204
                        break;

                    // TODO Move 401/407 to AuthenticationException after WAGON-587
                    case HttpStatus.SC_FORBIDDEN:
                    case HttpStatus.SC_UNAUTHORIZED:
                    case HttpStatus.SC_PROXY_AUTHENTICATION_REQUIRED:
                        EntityUtils.consumeQuietly(response.getEntity());
                        fireSessionConnectionRefused();
                        throw new AuthorizationException(formatAuthorizationMessage(
                                url, response.getCode(), response.getReasonPhrase(), getProxyInfo()));

                    case HttpStatus.SC_NOT_FOUND:
                    case HttpStatus.SC_GONE:
                        EntityUtils.consumeQuietly(response.getEntity());
                        throw new ResourceDoesNotExistException(formatResourceDoesNotExistMessage(
                                url, response.getCode(), response.getReasonPhrase(), getProxyInfo()));

                    case SC_TOO_MANY_REQUESTS:
                        if (httpEntity.isRepeatable()) {
                            EntityUtils.consumeQuietly(response.getEntity());
                            put(backoff(wait, url), resource, source, httpEntity, url);
                            return;
                        }
                    // fall through, the content was read and cannot be sent again
                    // add more entries here
                    default:
                        EntityUtils.consumeQuietly(response.getEntity());
                        TransferFailedException e = new TransferFailedException(formatTransferFailedMessage(
                                url, response.getCode(), response.getReasonPhrase(), getProxyInfo()));
                        fireTransferError(resource, e, TransferEvent.REQUEST_PUT);
                        throw e;
                }

                firePutCompleted(resource, source);

                EntityUtils.consume(response.getEntity());
            } finally {
                response.close();
            }
        } catch (IOException | HttpException | InterruptedException e) {
            fireTransferError(resource, e, TransferEvent.REQUEST_PUT);

            throw new TransferFailedException(formatTransferFailedMessage(url, getProxyInfo()), e);
        }
    }

    protected void mkdirs(String dirname) throws HttpException, IOException {
        // nothing to do
    }

    public boolean resourceExists(String resourceName) throws TransferFailedException, AuthorizationException {
        return resourceExists(getInitialBackoffSeconds(), resourceName);
    }

    private boolean resourceExists(int wait, String resourceName)
            throws TransferFailedException, AuthorizationException {
        String url = buildUrl(resourceName);
        HttpHead headMethod = new HttpHead(url);
        try {
            CloseableHttpResponse response = execute(headMethod);
            try {
                int statusCode = response.getCode();
                boolean result;
                switch (statusCode) {
                    case HttpStatus.SC_OK:
                        result = true;
                        break;
                    case HttpStatus.SC_NOT_MODIFIED:
                        result = true;
                        break;

                    // TODO Move 401/407 to AuthenticationException after WAGON-587
                    case HttpStatus.SC_FORBIDDEN:
                    case HttpStatus.SC_UNAUTHORIZED:
                    case HttpStatus.SC_PROXY_AUTHENTICATION_REQUIRED:
                        throw new AuthorizationException(formatAuthorizationMessage(
                                url, response.getCode(), response.getReasonPhrase(), getProxyInfo()));

                    case HttpStatus.SC_NOT_FOUND:
                    case HttpStatus.SC_GONE:
                        result = false;
                        break;

                    case SC_TOO_MANY_REQUESTS:
                        return resourceExists(backoff(wait, resourceName), resourceName);

                    // add more entries here
                    default:
                        throw new TransferFailedException(formatTransferFailedMessage(
                                url, response.getCode(), response.getReasonPhrase(), getProxyInfo()));
                }

                return result;
            } finally {
                response.close();
            }
        } catch (IOException | HttpException | InterruptedException e) {
            throw new TransferFailedException(formatTransferFailedMessage(url, getProxyInfo()), e);
        }
    }

    protected CloseableHttpResponse execute(HttpUriRequest httpMethod) throws HttpException, IOException {
        setHeaders(httpMethod);
        String userAgent = getUserAgent(httpMethod);
        if (userAgent != null) {
            httpMethod.setHeader(HttpHeaders.USER_AGENT, userAgent);
        }

        RequestConfig.Builder requestConfigBuilder = RequestConfig.custom();
        // WAGON-273: default the cookie-policy to browser compatible
        requestConfigBuilder.setCookieSpec(StandardCookieSpec.RELAXED);

        Repository repo = getRepository();
        ProxyInfo proxyInfo = getProxyInfo(repo.getProtocol(), repo.getHost());
        if (proxyInfo != null) {
            HttpHost proxy = new HttpHost(proxyInfo.getHost(), proxyInfo.getPort());
            requestConfigBuilder.setProxy(proxy);
            if (proxyInfo.getNtlmHost() != null || proxyInfo.getNtlmDomain() != null) {
                // HttpClient 5 does not select NTLM unless it is asked to
                requestConfigBuilder.setProxyPreferredAuthSchemes(Collections.singletonList(StandardAuthScheme.NTLM));
            }
        }

        requestConfigBuilder.setConnectTimeout(getTimeout(), TimeUnit.MILLISECONDS);
        requestConfigBuilder.setResponseTimeout(getReadTimeout(), TimeUnit.MILLISECONDS);
        // We don't apply this to MKCOL because RFC 7231 says that this will not work without a body
        // and our MKCOL requests don't have a body. They will logically behave like GET.
        if (httpMethod instanceof HttpPut) {
            requestConfigBuilder.setExpectContinueEnabled(true);
        }

        HttpMethodConfiguration config =
                httpConfiguration == null ? null : httpConfiguration.getMethodConfiguration(httpMethod);
        if (config != null) {
            ConfigurationUtils.copyConfig(config, requestConfigBuilder);
        }

        HttpClientContext localContext = HttpClientContext.create();
        localContext.setCredentialsProvider(credentialsProvider);
        localContext.setAuthCache(authCache);
        localContext.setCookieStore(cookieStore);
        localContext.setRequestConfig(requestConfigBuilder.build());
        if (config != null) {
            ConfigurationUtils.copyConfig(config, localContext);
        }
        if (ORIGIN_SCOPED_HEADERS) {
            // configured headers stay with the repository they were configured for, see
            // OriginScopedHeadersInterceptor: a redirect to another origin does not carry them
            localContext.setAttribute(
                    OriginScopedHeadersInterceptor.ORIGIN,
                    new HttpHost(repo.getProtocol(), repo.getHost(), repo.getPort()));
            localContext.setAttribute(OriginScopedHeadersInterceptor.HEADER_NAMES, configuredHeaderNames(config));
        }

        // an upload is preemptive unless usePreemptive says otherwise: a server that answers 401 while the body is
        // on its way breaks the retry, and a streamed body cannot be sent a second time
        boolean usePreemptive = config != null && config.isUsePreemptiveSet()
                ? config.isUsePreemptive()
                : httpMethod instanceof HttpPut;
        if (usePreemptive) {
            HttpHost targetHost = new HttpHost(repo.getProtocol(), repo.getHost(), repo.getPort());
            AuthScope targetScope = getBasicAuthScope().getScope(targetHost);

            Credentials credentials = credentialsProvider.getCredentials(targetScope, null);
            if (credentials != null) {
                BasicScheme targetAuth = new BasicScheme(StandardCharsets.UTF_8);
                // HttpClient 5 requires the credentials to be handed to the scheme for preemptive auth.
                targetAuth.initPreemptive(credentials);
                authCache.put(targetHost, targetAuth);
            }
        }

        if (proxyInfo != null) {
            if (proxyInfo.getHost() != null) {
                HttpHost proxyHost = new HttpHost(proxyInfo.getHost(), proxyInfo.getPort());
                AuthScope proxyScope = getProxyBasicAuthScope().getScope(proxyHost);

                Credentials proxyCredentials = credentialsProvider.getCredentials(proxyScope, null);
                // NTLM has to wait for the challenge of the proxy, and a BasicScheme rejects its credentials
                if (proxyCredentials != null && !(proxyCredentials instanceof NTCredentials)) {
                    // HttpClient 5 has no challenge state on the scheme; credentials are bound
                    // to the scheme and the AuthScope selects the right one from the cache.
                    BasicScheme proxyAuth = new BasicScheme(StandardCharsets.UTF_8);
                    proxyAuth.initPreemptive(proxyCredentials);
                    authCache.put(proxyHost, proxyAuth);
                }
            }
        }

        return httpClient.execute(httpMethod, localContext);
    }

    /**
     * Whether headers configured for a repository are sent only to that repository's origin (the default). Set the
     * system property {@code maven.wagon.http.originScopedHeaders} to {@code false} to send them on redirects to
     * other hosts as well, as earlier versions did.
     */
    private static final boolean ORIGIN_SCOPED_HEADERS =
            Boolean.parseBoolean(System.getProperty("maven.wagon.http.originScopedHeaders", "true"));

    private Set<String> configuredHeaderNames(HttpMethodConfiguration config) {
        Set<String> names = new HashSet<>();
        if (httpHeaders != null) {
            for (Object key : httpHeaders.keySet()) {
                names.add(String.valueOf(key));
            }
        }
        Header[] headers = config == null ? null : config.asRequestHeaders();
        if (headers != null) {
            for (Header header : headers) {
                names.add(header.getName());
            }
        }
        // the User-Agent identifies the client, not the repository, and is safe to keep on any host
        names.remove(HttpHeaders.USER_AGENT);
        return names;
    }

    public void setHeaders(HttpUriRequest method) {
        HttpMethodConfiguration config =
                httpConfiguration == null ? null : httpConfiguration.getMethodConfiguration(method);
        if (config == null || config.isUseDefaultHeaders()) {
            // TODO: merge with the other headers and have some better defaults, unify with lightweight headers
            method.addHeader("Cache-control", "no-cache");
            method.addHeader("Pragma", "no-cache");
        }

        if (httpHeaders != null) {
            for (Map.Entry<Object, Object> entry : httpHeaders.entrySet()) {
                method.setHeader((String) entry.getKey(), (String) entry.getValue());
            }
        }

        Header[] headers = config == null ? null : config.asRequestHeaders();
        if (headers != null) {
            for (Header header : headers) {
                method.setHeader(header);
            }
        }

        Header userAgentHeader = method.getFirstHeader(HttpHeaders.USER_AGENT);
        if (userAgentHeader == null) {
            String userAgent = getUserAgent(method);
            if (userAgent != null) {
                method.setHeader(HttpHeaders.USER_AGENT, userAgent);
            }
        }
    }

    protected String getUserAgent(HttpUriRequest method) {
        if (httpHeaders != null) {
            String value = (String) httpHeaders.get(HttpHeaders.USER_AGENT);
            if (value != null) {
                return value;
            }
        }
        HttpMethodConfiguration config =
                httpConfiguration == null ? null : httpConfiguration.getMethodConfiguration(method);

        if (config != null) {
            return (String) config.getHeaders().get(HttpHeaders.USER_AGENT);
        }
        return null;
    }

    /**
     * getUrl
     * Implementors can override this to remove unwanted parts of the url such as role-hints
     *
     * @param repository
     * @return
     */
    protected String getURL(Repository repository) {
        return repository.getUrl();
    }

    public HttpConfiguration getHttpConfiguration() {
        return httpConfiguration;
    }

    public void setHttpConfiguration(HttpConfiguration httpConfiguration) {
        this.httpConfiguration = httpConfiguration;
    }

    /**
     * Get the override values for standard HttpClient AuthScope
     *
     * @return the basicAuth
     */
    public BasicAuthScope getBasicAuthScope() {
        if (basicAuth == null) {
            basicAuth = new BasicAuthScope();
        }
        return basicAuth;
    }

    /**
     * Set the override values for standard HttpClient AuthScope
     *
     * @param basicAuth the AuthScope to set
     */
    public void setBasicAuthScope(BasicAuthScope basicAuth) {
        this.basicAuth = basicAuth;
    }

    /**
     * Get the override values for proxy HttpClient AuthScope
     *
     * @return the proxyAuth
     */
    public BasicAuthScope getProxyBasicAuthScope() {
        if (proxyAuth == null) {
            proxyAuth = new BasicAuthScope();
        }
        return proxyAuth;
    }

    /**
     * Set the override values for proxy HttpClient AuthScope
     *
     * @param proxyAuth the AuthScope to set
     */
    public void setProxyBasicAuthScope(BasicAuthScope proxyAuth) {
        this.proxyAuth = proxyAuth;
    }

    public void fillInputData(InputData inputData)
            throws TransferFailedException, ResourceDoesNotExistException, AuthorizationException {
        fillInputData(getInitialBackoffSeconds(), inputData);
    }

    private void fillInputData(int wait, InputData inputData)
            throws TransferFailedException, ResourceDoesNotExistException, AuthorizationException {
        Resource resource = inputData.getResource();

        String url = buildUrl(resource);
        HttpGet getMethod = new HttpGet(url);
        long timestamp = resource.getLastModified();
        if (timestamp > 0) {
            Header hdr =
                    new BasicHeader("If-Modified-Since", DateUtils.formatStandardDate(Instant.ofEpochMilli(timestamp)));
            fireTransferDebug("sending ==> " + hdr + "(" + timestamp + ")");
            getMethod.addHeader(hdr);
        }

        try {
            CloseableHttpResponse response = execute(getMethod);
            closeable = response;

            fireTransferDebug(
                    formatTransferDebugMessage(url, response.getCode(), response.getReasonPhrase(), getProxyInfo()));
            int statusCode = response.getCode();

            switch (statusCode) {
                case HttpStatus.SC_OK:
                    break;

                case HttpStatus.SC_NOT_MODIFIED:
                    // return, leaving last modified set to original value so getIfNewer should return unmodified
                    return;

                // TODO Move 401/407 to AuthenticationException after WAGON-587
                case HttpStatus.SC_FORBIDDEN:
                case HttpStatus.SC_UNAUTHORIZED:
                case HttpStatus.SC_PROXY_AUTHENTICATION_REQUIRED:
                    EntityUtils.consumeQuietly(response.getEntity());
                    fireSessionConnectionRefused();
                    throw new AuthorizationException(formatAuthorizationMessage(
                            url, response.getCode(), response.getReasonPhrase(), getProxyInfo()));

                case HttpStatus.SC_NOT_FOUND:
                case HttpStatus.SC_GONE:
                    EntityUtils.consumeQuietly(response.getEntity());
                    throw new ResourceDoesNotExistException(formatResourceDoesNotExistMessage(
                            url, response.getCode(), response.getReasonPhrase(), getProxyInfo()));

                case SC_TOO_MANY_REQUESTS:
                    EntityUtils.consumeQuietly(response.getEntity());
                    fillInputData(backoff(wait, url), inputData);
                    return;

                // add more entries here
                default:
                    EntityUtils.consumeQuietly(response.getEntity());
                    cleanupGetTransfer(resource);
                    TransferFailedException e = new TransferFailedException(formatTransferFailedMessage(
                            url, response.getCode(), response.getReasonPhrase(), getProxyInfo()));
                    fireTransferError(resource, e, TransferEvent.REQUEST_GET);
                    throw e;
            }

            Header contentLengthHeader = response.getFirstHeader("Content-Length");

            if (contentLengthHeader != null) {
                try {
                    long contentLength = Long.parseLong(contentLengthHeader.getValue());

                    resource.setContentLength(contentLength);
                } catch (NumberFormatException e) {
                    fireTransferDebug(
                            "error parsing content length header '" + contentLengthHeader.getValue() + "' " + e);
                }
            }

            Header lastModifiedHeader = response.getFirstHeader("Last-Modified");
            if (lastModifiedHeader != null) {
                Date lastModified = DateUtils.parseDate(lastModifiedHeader.getValue());
                if (lastModified != null) {
                    resource.setLastModified(lastModified.getTime());
                    fireTransferDebug(
                            "last-modified = " + lastModifiedHeader.getValue() + " (" + lastModified.getTime() + ")");
                }
            }

            HttpEntity entity = response.getEntity();
            if (entity != null) {
                inputData.setInputStream(entity.getContent());
            }
        } catch (IOException | HttpException | InterruptedException e) {
            fireTransferError(resource, e, TransferEvent.REQUEST_GET);

            throw new TransferFailedException(formatTransferFailedMessage(url, getProxyInfo()), e);
        }
    }

    protected void cleanupGetTransfer(Resource resource) {
        if (closeable != null) {
            try {
                closeable.close();
            } catch (IOException ignore) {
                // ignore
            }
        }
    }

    @Override
    public void putFromStream(InputStream stream, String destination)
            throws TransferFailedException, ResourceDoesNotExistException, AuthorizationException {
        putFromStream(stream, destination, -1, -1);
    }

    @Override
    protected void putFromStream(InputStream stream, Resource resource)
            throws TransferFailedException, AuthorizationException, ResourceDoesNotExistException {
        putFromStream(stream, resource.getName(), -1, -1);
    }

    public Properties getHttpHeaders() {
        return httpHeaders;
    }

    public void setHttpHeaders(Properties httpHeaders) {
        this.httpHeaders = httpHeaders;
    }

    @Override
    public void fillOutputData(OutputData outputData) throws TransferFailedException {
        // no needed in this implementation but throw an Exception if used
        throw new IllegalStateException("this wagon http client must not use fillOutputData");
    }

    protected CredentialsStore getCredentialsProvider() {
        return credentialsProvider;
    }

    protected AuthCache getAuthCache() {
        return authCache;
    }

    public int getInitialBackoffSeconds() {
        return initialBackoffSeconds;
    }

    public void setInitialBackoffSeconds(int initialBackoffSeconds) {
        this.initialBackoffSeconds = initialBackoffSeconds;
    }

    public static int getMaxBackoffWaitSeconds() {
        return MAX_BACKOFF_WAIT_SECONDS;
    }
}
