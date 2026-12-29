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
import java.nio.charset.StandardCharsets;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

/**
 * Answers every request with a status code and a message in the body.
 *
 * @since 3.6.0
 */
public class ErrorCodeHandler implements HttpHandler {
    private final int code;

    private final String message;

    public ErrorCodeHandler(final int code, final String message) {
        this.code = code;
        this.message = message;
    }

    @Override
    public void handle(final HttpExchange exchange) throws IOException {
        byte[] body = message.getBytes(StandardCharsets.UTF_8);
        if (body.length == 0 || "HEAD".equals(exchange.getRequestMethod())) {
            // the server of Java 8 can drop a persistent connection after a response without a body
            exchange.getResponseHeaders().set("Connection", "close");
            exchange.sendResponseHeaders(code, -1);
        } else {
            exchange.sendResponseHeaders(code, body.length);
            exchange.getResponseBody().write(body);
        }
        exchange.close();
    }
}
