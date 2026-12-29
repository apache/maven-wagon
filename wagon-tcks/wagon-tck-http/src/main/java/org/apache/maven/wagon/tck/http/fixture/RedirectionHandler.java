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

import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

/**
 * Redirects to a target, directly or after a number of redirects to itself.
 *
 * @since 3.6.0
 */
public class RedirectionHandler implements HttpHandler {
    private final String targetPath;

    private final int code;

    private final int maxRedirects;

    private final AtomicInteger redirectCount = new AtomicInteger();

    private final String myPath;

    public RedirectionHandler(final int code, final String targetPath) {
        this(code, null, targetPath, 1);
    }

    /**
     * @param code the status code of the redirect
     * @param myPath the path of this handler, relative to itself
     * @param targetPath the location of the last redirect
     * @param maxRedirects the number of redirects to this handler before the one to the target, negative for no limit
     */
    public RedirectionHandler(final int code, final String myPath, final String targetPath, final int maxRedirects) {
        this.code = code;
        this.myPath = myPath;
        this.targetPath = targetPath;
        this.maxRedirects = maxRedirects;
    }

    public int getRedirectCount() {
        return redirectCount.get();
    }

    @Override
    public void handle(final HttpExchange exchange) throws IOException {
        int count = redirectCount.incrementAndGet();
        String location;
        if (myPath == null) {
            location = targetPath;
        } else if (maxRedirects < 0) {
            location = myPath;
        } else if (count <= maxRedirects) {
            location = myPath + "/" + count;
        } else {
            location = targetPath;
        }

        exchange.getResponseHeaders().set("Location", location);
        // the server of Java 8 can drop a persistent connection after a response without a body
        exchange.getResponseHeaders().set("Connection", "close");
        exchange.sendResponseHeaders(code, -1);
        exchange.close();
    }
}
