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
package org.apache.maven.wagon.providers.webdav;

import java.io.File;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

/**
 * The part of a WebDAV server that the provider uses, except {@code PUT}: {@code MKCOL}, {@code PROPFIND},
 * {@code GET} and {@code HEAD}.
 */
class WebDavHandler implements HttpHandler {
    private static final int MULTI_STATUS = 207;

    private static final byte[] EMPTY = new byte[0];

    private final File root;

    WebDavHandler(File root) {
        this.root = root;
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        File file = new File(root, exchange.getRequestURI().getPath());
        switch (exchange.getRequestMethod()) {
            case "MKCOL":
                respond(exchange, createCollection(file), EMPTY);
                break;
            case "PROPFIND":
                if (file.exists()) {
                    exchange.getResponseHeaders().set("Content-Type", "application/xml; charset=utf-8");
                    respond(exchange, MULTI_STATUS, properties(exchange, file).getBytes(StandardCharsets.UTF_8));
                } else {
                    respond(exchange, HttpURLConnection.HTTP_NOT_FOUND, EMPTY);
                }
                break;
            case "GET":
            case "HEAD":
                sendFile(exchange, file);
                break;
            default:
                respond(exchange, HttpURLConnection.HTTP_NOT_IMPLEMENTED, EMPTY);
        }
    }

    private static void sendFile(HttpExchange exchange, File file) throws IOException {
        if (!file.isFile()) {
            respond(exchange, HttpURLConnection.HTTP_NOT_FOUND, EMPTY);
            return;
        }
        Instant lastModified =
                Files.getLastModifiedTime(file.toPath()).toInstant().truncatedTo(ChronoUnit.SECONDS);
        if (!isModifiedSince(lastModified, exchange.getRequestHeaders().getFirst("If-Modified-Since"))) {
            respond(exchange, HttpURLConnection.HTTP_NOT_MODIFIED, EMPTY);
            return;
        }
        exchange.getResponseHeaders()
                .set(
                        "Last-Modified",
                        DateTimeFormatter.RFC_1123_DATE_TIME.format(lastModified.atOffset(ZoneOffset.UTC)));
        respond(exchange, HttpURLConnection.HTTP_OK, Files.readAllBytes(file.toPath()));
    }

    /**
     * Accepts the format that {@code wagon-http} sends too, in which the month is between hyphens.
     */
    private static boolean isModifiedSince(Instant lastModified, String date) {
        if (date == null) {
            return true;
        }
        DateTimeFormatter format = date.indexOf('-') < 0
                ? DateTimeFormatter.RFC_1123_DATE_TIME
                : DateTimeFormatter.ofPattern("EEE, dd-MMM-yy HH:mm:ss zzz", Locale.US);
        return lastModified.isAfter(Instant.from(format.parse(date)));
    }

    /**
     * See RFC 4918, section 9.3.1.
     */
    private static int createCollection(File directory) {
        if (directory.exists()) {
            return HttpURLConnection.HTTP_BAD_METHOD;
        }
        return directory.mkdir() ? HttpURLConnection.HTTP_CREATED : HttpURLConnection.HTTP_CONFLICT;
    }

    private String properties(HttpExchange exchange, File file) throws IOException {
        List<File> files = new ArrayList<>();
        files.add(file);
        if (file.isDirectory() && !"0".equals(exchange.getRequestHeaders().getFirst("Depth"))) {
            Collections.addAll(files, file.listFiles());
        }

        StringBuilder xml = new StringBuilder("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n");
        xml.append("<D:multistatus xmlns:D=\"DAV:\">\n");
        for (File entry : files) {
            xml.append("<D:response><D:href>")
                    .append(href(entry))
                    .append("</D:href><D:propstat><D:prop><D:displayname>")
                    .append(entry.getName())
                    .append("</D:displayname><D:resourcetype>")
                    .append(entry.isDirectory() ? "<D:collection/>" : "")
                    .append("</D:resourcetype></D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat>")
                    .append("</D:response>\n");
        }
        return xml.append("</D:multistatus>\n").toString();
    }

    private String href(File file) throws IOException {
        String path = "/" + root.toPath().relativize(file.toPath()).toString().replace(File.separatorChar, '/');
        if (file.isDirectory() && !path.endsWith("/")) {
            path += "/";
        }
        try {
            return new URI(null, null, path, null).toASCIIString();
        } catch (URISyntaxException e) {
            throw new IOException("Cannot create a link to " + file, e);
        }
    }

    private static void respond(HttpExchange exchange, int status, byte[] body) throws IOException {
        while (exchange.getRequestBody().read() >= 0) {
            // the client has to send the whole request before it reads the response
        }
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
}
