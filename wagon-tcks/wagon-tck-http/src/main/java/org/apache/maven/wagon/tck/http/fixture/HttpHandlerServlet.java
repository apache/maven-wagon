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

import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import com.sun.net.httpserver.Authenticator;
import com.sun.net.httpserver.Filter;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpContext;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpPrincipal;
import com.sun.net.httpserver.HttpServer;

/**
 * Runs an {@link HttpHandler} in a servlet container. A response which the handler does not complete ends with a dropped
 * connection, because the server of the JDK does not complete it either.
 */
class HttpHandlerServlet extends HttpServlet {
    private static final long serialVersionUID = 1L;

    private final transient HttpContext context;

    HttpHandlerServlet(final String path, final HttpHandler handler) {
        this.context = new Context(path, handler);
    }

    @Override
    protected void service(final HttpServletRequest request, final HttpServletResponse response) throws IOException {
        Exchange exchange = new Exchange(context, request, response);
        boolean complete = false;
        try {
            context.getHandler().handle(exchange);
            complete = exchange.isComplete();
        } finally {
            if (!complete) {
                // drops the connection
                response.sendError(-1);
            }
        }
    }

    private static final class Context extends HttpContext {
        private final String path;

        private final HttpHandler handler;

        Context(final String path, final HttpHandler handler) {
            this.path = path;
            this.handler = handler;
        }

        @Override
        public HttpHandler getHandler() {
            return handler;
        }

        @Override
        public String getPath() {
            return path;
        }

        @Override
        public Map<String, Object> getAttributes() {
            return Collections.emptyMap();
        }

        @Override
        public List<Filter> getFilters() {
            return Collections.emptyList();
        }

        @Override
        public Authenticator getAuthenticator() {
            return null;
        }

        @Override
        public void setHandler(final HttpHandler newHandler) {
            throw new UnsupportedOperationException();
        }

        @Override
        public HttpServer getServer() {
            throw new UnsupportedOperationException();
        }

        @Override
        public Authenticator setAuthenticator(final Authenticator authenticator) {
            throw new UnsupportedOperationException();
        }
    }

    private static final class Exchange extends HttpExchange {
        private final HttpContext context;

        private final HttpServletRequest request;

        private final HttpServletResponse response;

        private final Headers requestHeaders = new Headers();

        private final Headers responseHeaders = new Headers();

        private InputStream requestBody;

        private OutputStream responseBody;

        private int responseCode = -1;

        private long remaining;

        private boolean closed;

        Exchange(final HttpContext context, final HttpServletRequest request, final HttpServletResponse response)
                throws IOException {
            this.context = context;
            this.request = request;
            this.response = response;
            this.requestBody = request.getInputStream();
            for (String name : Collections.list(request.getHeaderNames())) {
                for (String value : Collections.list(request.getHeaders(name))) {
                    requestHeaders.add(name, value);
                }
            }
        }

        @Override
        public Headers getRequestHeaders() {
            return requestHeaders;
        }

        @Override
        public Headers getResponseHeaders() {
            return responseHeaders;
        }

        @Override
        public URI getRequestURI() {
            String query = request.getQueryString();
            return URI.create(request.getRequestURI() + (query == null ? "" : "?" + query));
        }

        @Override
        public String getRequestMethod() {
            return request.getMethod();
        }

        @Override
        public HttpContext getHttpContext() {
            return context;
        }

        @Override
        public InputStream getRequestBody() {
            return requestBody;
        }

        @Override
        public OutputStream getResponseBody() {
            if (responseBody == null) {
                throw new IllegalStateException("The headers of the response have to be sent first");
            }
            return responseBody;
        }

        @Override
        public void sendResponseHeaders(final int code, final long length) throws IOException {
            if (responseCode != -1) {
                throw new IOException("The headers of the response are already sent");
            }
            responseCode = code;
            response.setStatus(code);
            responseHeaders.forEach((name, values) -> values.forEach(value -> response.addHeader(name, value)));
            if (length > 0) {
                response.setContentLengthLong(length);
            } else if (length < 0 && !responseHeaders.containsKey("Content-Length")) {
                response.setContentLength(0);
            }
            if (length < 0 || "HEAD".equals(request.getMethod())) {
                closed = true;
            } else {
                remaining = length;
            }
            if (responseBody == null) {
                responseBody = new ResponseBody(response.getOutputStream());
            }
            // the client receives them even if the handler does not complete the response
            response.flushBuffer();
        }

        boolean isComplete() {
            return responseCode != -1 && closed && remaining <= 0;
        }

        @Override
        public void close() {
            closed = true;
            if (responseBody != null) {
                try {
                    responseBody.close();
                } catch (IOException e) {
                    // the client closed the connection
                }
            }
        }

        @Override
        public InetSocketAddress getRemoteAddress() {
            return new InetSocketAddress(request.getRemoteAddr(), request.getRemotePort());
        }

        @Override
        public InetSocketAddress getLocalAddress() {
            return new InetSocketAddress(request.getLocalAddr(), request.getLocalPort());
        }

        @Override
        public int getResponseCode() {
            return responseCode;
        }

        @Override
        public String getProtocol() {
            return request.getProtocol();
        }

        @Override
        public Object getAttribute(final String name) {
            return request.getAttribute(name);
        }

        @Override
        public void setAttribute(final String name, final Object value) {
            request.setAttribute(name, value);
        }

        @Override
        public void setStreams(final InputStream input, final OutputStream output) {
            if (input != null) {
                requestBody = input;
            }
            if (output != null) {
                responseBody = output;
            }
        }

        @Override
        public HttpPrincipal getPrincipal() {
            return null;
        }

        /**
         * Keeps the end of a response with a known length until the handler closes it. The container would complete the
         * response earlier, and a missing {@code close()} would be noticed only in Wagon 4.
         */
        private final class ResponseBody extends FilterOutputStream {
            private final boolean knownLength = remaining > 0;

            private byte[] end = {};

            ResponseBody(final OutputStream out) {
                super(out);
            }

            @Override
            public void write(final int b) throws IOException {
                write(new byte[] {(byte) b}, 0, 1);
            }

            @Override
            public void write(final byte[] bytes, final int offset, final int length) throws IOException {
                if (knownLength && length > remaining) {
                    throw new IOException("The body is longer than the announced length");
                }
                writeEnd();
                remaining -= length;
                if (knownLength && remaining == 0) {
                    end = Arrays.copyOfRange(bytes, offset, offset + length);
                } else {
                    out.write(bytes, offset, length);
                }
            }

            private void writeEnd() throws IOException {
                out.write(end);
                end = new byte[0];
            }

            @Override
            public void close() throws IOException {
                writeEnd();
                closed = true;
            }
        }
    }
}
