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
import java.io.InputStream;
import java.lang.reflect.Method;
import java.net.InetSocketAddress;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import org.apache.maven.wagon.Wagon;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.TestInfo;

/**
 * User: jdumay Date: 24/01/2008 Time: 18:15:53
 */
public abstract class HttpWagonHttpServerTestCase {
    private final ExecutorService executor = Executors.newCachedThreadPool();

    private HttpServer server;

    private String testName;

    @BeforeEach
    protected void setTestName(TestInfo testInfo) {
        testName = testInfo.getTestMethod().map(Method::getName).orElseGet(testInfo::getDisplayName);
    }

    protected final String getName() {
        return testName;
    }

    protected Wagon getWagon() throws Exception {
        return new HttpWagon();
    }

    protected void startServer(HttpHandler handler) throws IOException {
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", handler);
        server.setExecutor(executor);
        server.start();
    }

    protected void stopServer() {
        server.stop(0);
        executor.shutdownNow();
    }

    protected final int getPort() {
        return server.getAddress().getPort();
    }

    /**
     * Reads the rest of the request and answers it without a body.
     */
    protected static void respond(HttpExchange exchange, int status) throws IOException {
        InputStream body = exchange.getRequestBody();
        while (body.read() >= 0) {
            // the client has to send the whole request before it reads the response
        }
        // the server of JDK 8 can drop a connection that is used again after a response without a body
        exchange.getResponseHeaders().set("Connection", "close");
        exchange.sendResponseHeaders(status, -1);
        exchange.close();
    }
}
