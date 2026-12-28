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

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URL;
import java.net.URLClassLoader;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpServer;
import org.apache.hc.client5.http.HttpRequestRetryStrategy;
import org.apache.hc.client5.http.RequestRetryStrategy;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.classic.methods.HttpHead;
import org.apache.hc.client5.http.classic.methods.HttpPut;
import org.apache.hc.client5.http.impl.DefaultHttpRequestRetryStrategy;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.protocol.HttpClientContext;
import org.apache.hc.core5.http.HttpRequest;
import org.apache.hc.core5.http.io.entity.StringEntity;
import org.apache.hc.core5.http.message.BasicHttpResponse;
import org.apache.hc.core5.http.protocol.HttpContext;
import org.apache.hc.core5.util.TimeValue;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

public class AbstractHttpClientWagonTest {

    private static final String SERVICE_UNAVAILABLE = "maven.wagon.http.serviceUnavailableRetryStrategy.";

    @Test
    public void retryableConfigurationDefaultTest() throws Exception {
        doTestHttpClient(() -> {
            HttpRequestRetryStrategy handler = getCurrentHandler();
            assertNotNull(handler);
            assertTrue(handler instanceof DefaultHttpRequestRetryStrategy);
            assertEquals(3, field(handler, "maxRetries"));
        });
    }

    @Test
    public void retryableConfigurationCountTest() throws Exception {
        doTestHttpClient(() -> {
            System.setProperty("maven.wagon.http.retryHandler.class", "default");
            System.setProperty("maven.wagon.http.retryHandler.count", "5");

            HttpRequestRetryStrategy handler = getCurrentHandler();
            assertNotNull(handler);
            assertTrue(handler instanceof DefaultHttpRequestRetryStrategy);
            assertEquals(5, field(handler, "maxRetries"));
        });
    }

    @Test
    public void retryableConfigurationSentTest() throws Exception {
        doTestHttpClient(() -> {
            System.setProperty("maven.wagon.http.retryHandler.class", "default");
            System.setProperty("maven.wagon.http.retryHandler.requestSentEnabled", "true");

            HttpRequestRetryStrategy handler = getCurrentHandler();
            assertNotNull(handler);
            assertTrue(handler instanceof DefaultHttpRequestRetryStrategy);
            assertEquals(3, field(handler, "maxRetries"));
            assertTrue(isRetriedWhenSent(handler, new HttpHead("/")));
        });
    }

    @Test
    public void retryableConfigurationExceptionsTest() throws Exception {
        doTestHttpClient(() -> {
            System.setProperty("maven.wagon.http.retryHandler.class", "default");
            System.setProperty("maven.wagon.http.retryHandler.nonRetryableClasses", IOException.class.getName());

            HttpRequestRetryStrategy handler = getCurrentHandler();
            assertNotNull(handler);
            assertTrue(handler instanceof DefaultHttpRequestRetryStrategy);
            assertEquals(3, field(handler, "maxRetries"));

            try {
                Set<?> exceptions = (Set<?>) field(handler, "nonRetriableIOExceptionClasses");
                assertEquals(1, exceptions.size());
                assertTrue(exceptions.contains(IOException.class));
            } catch (RuntimeException e) {
                fail(e.getMessage());
            }
        });
    }

    @Test
    void statusIsNotRetriedByDefault() throws Exception {
        doTestHttpClient(() -> {
            System.setProperty(SERVICE_UNAVAILABLE + "maxRetries", "2");
            System.setProperty(SERVICE_UNAVAILABLE + "retryInterval", "200");

            assertFalse(isRetried(503, 1));
            assertFalse(isRetried(429, 1));
        });
    }

    @Test
    void defaultServiceUnavailableRetryStrategy() throws Exception {
        doTestHttpClient(() -> {
            System.setProperty(SERVICE_UNAVAILABLE + "class", "default");
            System.setProperty(SERVICE_UNAVAILABLE + "maxRetries", "4");
            System.setProperty(SERVICE_UNAVAILABLE + "retryInterval", "200");

            assertTrue(isRetried(503, 4));
            assertFalse(isRetried(503, 5));
            assertFalse(isRetried(429, 1));
            assertFalse(isRetried(500, 1));
            assertEquals(200, statusRetry(503, 1).get().toMilliseconds());
        });
    }

    @Test
    void standardServiceUnavailableRetryStrategy() throws Exception {
        doTestHttpClient(() -> {
            System.setProperty(SERVICE_UNAVAILABLE + "class", "standard");

            for (int status : new int[] {408, 429, 500, 502, 503, 504}) {
                assertTrue(isRetried(status, 5), "status " + status);
            }
            assertFalse(isRetried(503, 6));
            assertFalse(isRetried(404, 1));
        });
    }

    @Test
    void unknownServiceUnavailableRetryStrategyIsIgnored() throws Exception {
        doTestHttpClient(() -> {
            System.setProperty(SERVICE_UNAVAILABLE + "class", "com.example.Strategy");

            assertFalse(isRetried(503, 1));
        });
    }

    @Test
    void connectionErrorsAreFinal() throws Exception {
        for (String retryHandler : new String[] {"default", "standard"}) {
            doTestHttpClient(() -> {
                System.setProperty("maven.wagon.http.retryHandler.class", retryHandler);

                HttpRequestRetryStrategy handler = getCurrentHandler();
                HttpGet get = new HttpGet("/");
                assertFalse(handler.retryRequest(get, new ConnectException(), 1, null));
                assertFalse(handler.retryRequest(get, new UnknownHostException(), 1, null));
                assertTrue(handler.retryRequest(get, new IOException(), 1, null));
            });
        }
    }

    @Test
    void uploadIsRepeatedAfterAnErrorUnlessTheHandlerIsDefault() throws Exception {
        HttpPut put = new HttpPut("/");
        put.setEntity(new StringEntity("content"));
        doTestHttpClient(() -> assertTrue(isRetriedWhenSent(getCurrentHandler(), put)));
        doTestHttpClient(() -> {
            System.setProperty("maven.wagon.http.retryHandler.class", "default");
            assertFalse(isRetriedWhenSent(getCurrentHandler(), put));
        });
        doTestHttpClient(() -> {
            System.setProperty("maven.wagon.http.retryHandler.class", "default");
            System.setProperty("maven.wagon.http.retryHandler.requestSentEnabled", "true");
            assertTrue(isRetriedWhenSent(getCurrentHandler(), put));
        });
    }

    private boolean isRetried(int status, int execCount) {
        assertFalse(getCurrentHandler().retryRequest(new BasicHttpResponse(status), execCount, null));
        return statusRetry(status, execCount).isPresent();
    }

    private Optional<TimeValue> statusRetry(int status, int execCount) {
        return invoke("createStatusRetryStrategy", RequestRetryStrategy.class)
                .retryRequest(new HttpGet("/"), new BasicHttpResponse(status), execCount, null);
    }

    @Test
    void negativeRetryCountDoesNotRetry() throws Exception {
        doTestHttpClient(() -> {
            System.setProperty("maven.wagon.http.retryHandler.count", "-1");

            assertFalse(isRetriedWhenSent(getCurrentHandler(), new HttpGet("/")));
        });
    }

    @Test
    void errorsAndStatusesAreCountedSeparately() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            int request = requests.incrementAndGet();
            if (request != 4) {
                exchange.getResponseHeaders().add("Connection", "close");
                exchange.sendResponseHeaders(request < 4 ? 503 : 200, -1);
            }
            exchange.close();
        });
        server.start();
        try {
            doTestHttpClient(() -> {
                System.setProperty(SERVICE_UNAVAILABLE + "class", "default");
                System.setProperty(SERVICE_UNAVAILABLE + "retryInterval", "1");
                System.setProperty("maven.wagon.http.retryHandler.count", "1");

                HttpGet get =
                        new HttpGet("http://127.0.0.1:" + server.getAddress().getPort() + "/");
                try {
                    int status = invoke("getHttpClient", CloseableHttpClient.class)
                            .execute(get, response -> response.getCode());
                    assertEquals(200, status);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
        } finally {
            server.stop(0);
        }
        assertEquals(5, requests.get());
    }

    private static boolean isRetriedWhenSent(HttpRequestRetryStrategy handler, HttpRequest request) {
        HttpContext context = HttpClientContext.create();
        context.setAttribute("org.apache.maven.wagon.shared.http.WagonRequestExecutor.requestSent", true);
        return handler.retryRequest(request, new IOException(), 1, context);
    }

    private static Object field(Object target, String name) {
        try {
            Class<?> clazz = target.getClass();
            Field field = null;
            while (field == null && clazz != null) {
                try {
                    field = clazz.getDeclaredField(name);
                } catch (NoSuchFieldException e) {
                    clazz = clazz.getSuperclass();
                }
            }
            if (field == null) {
                throw new IllegalStateException("No field " + name);
            }
            field.setAccessible(true);
            return field.get(target);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    private HttpRequestRetryStrategy getCurrentHandler() {
        return invoke("createRetryHandler", HttpRequestRetryStrategy.class);
    }

    private static <T> T invoke(String name, Class<T> type) {
        try {
            Class<?> impl = Thread.currentThread()
                    .getContextClassLoader()
                    .loadClass("org.apache.maven.wagon.shared.http.AbstractHttpClientWagon");
            Method method = impl.getDeclaredMethod(name);
            method.setAccessible(true);
            return type.cast(method.invoke(null));
        } catch (final Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private void doTestHttpClient(final Runnable test) throws Exception {
        final String classpath = System.getProperty("java.class.path");
        final String[] paths = classpath.split(File.pathSeparator);
        final Collection<URL> urls = new ArrayList<>(paths.length);
        for (final String path : paths) {
            urls.add(new File(path).toURI().toURL());
        }
        final URLClassLoader loader = new URLClassLoader(urls.toArray(new URL[paths.length]), new ClassLoader() {
            @Override
            protected Class<?> loadClass(final String name, final boolean resolve) throws ClassNotFoundException {
                if (name.startsWith("org.apache.maven.wagon.shared.http")) {
                    throw new ClassNotFoundException(name);
                }
                return super.loadClass(name, resolve);
            }
        });
        final Thread thread = Thread.currentThread();
        final ClassLoader contextClassLoader = thread.getContextClassLoader();
        String retryClass = System.getProperty("maven.wagon.http.retryHandler.class");
        String retryCount = System.getProperty("maven.wagon.http.retryHandler.count");
        String retrySent = System.getProperty("maven.wagon.http.retryHandler.requestSentEnabled");
        String retryExceptions = System.getProperty("maven.wagon.http.retryHandler.nonRetryableClasses");
        String unavailableClass = System.getProperty(SERVICE_UNAVAILABLE + "class");
        String unavailableRetries = System.getProperty(SERVICE_UNAVAILABLE + "maxRetries");
        String unavailableInterval = System.getProperty(SERVICE_UNAVAILABLE + "retryInterval");
        try {
            System.clearProperty(SERVICE_UNAVAILABLE + "class");
            System.clearProperty(SERVICE_UNAVAILABLE + "maxRetries");
            System.clearProperty(SERVICE_UNAVAILABLE + "retryInterval");
            System.clearProperty("maven.wagon.http.retryHandler.class");
            System.clearProperty("maven.wagon.http.retryHandler.count");
            System.clearProperty("maven.wagon.http.retryHandler.requestSentEnabled");
            System.clearProperty("maven.wagon.http.retryHandler.nonRetryableClasses");
            thread.setContextClassLoader(loader);
            test.run();
        } finally {
            restore(SERVICE_UNAVAILABLE + "class", unavailableClass);
            restore(SERVICE_UNAVAILABLE + "maxRetries", unavailableRetries);
            restore(SERVICE_UNAVAILABLE + "retryInterval", unavailableInterval);
            restore("maven.wagon.http.retryHandler.class", retryClass);
            restore("maven.wagon.http.retryHandler.count", retryCount);
            restore("maven.wagon.http.retryHandler.requestSentEnabled", retrySent);
            restore("maven.wagon.http.retryHandler.nonRetryableClasses", retryExceptions);
            thread.setContextClassLoader(contextClassLoader);
            loader.close();
        }
    }

    private static void restore(String key, String value) {
        if (value == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, value);
        }
    }
}
