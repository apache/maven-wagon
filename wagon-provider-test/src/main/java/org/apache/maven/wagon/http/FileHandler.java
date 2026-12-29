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
import java.util.Locale;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

/**
 * Sends the files of a directory, and a page with links for a directory.
 */
class FileHandler implements HttpHandler {
    private final File root;

    FileHandler(File root) {
        this.root = root;
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        File file = new File(root, exchange.getRequestURI().getPath());
        if (file.isDirectory()) {
            exchange.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
            HttpWagonTestCase.respond(exchange, HttpURLConnection.HTTP_OK, list(file));
            return;
        }
        if (!file.isFile()) {
            HttpWagonTestCase.respond(exchange, HttpURLConnection.HTTP_NOT_FOUND, new byte[0]);
            return;
        }

        Instant lastModified =
                Files.getLastModifiedTime(file.toPath()).toInstant().truncatedTo(ChronoUnit.SECONDS);
        if (!isModifiedSince(lastModified, exchange.getRequestHeaders().getFirst("If-Modified-Since"))) {
            HttpWagonTestCase.respond(exchange, HttpURLConnection.HTTP_NOT_MODIFIED, new byte[0]);
            return;
        }
        exchange.getResponseHeaders()
                .set(
                        "Last-Modified",
                        DateTimeFormatter.RFC_1123_DATE_TIME.format(lastModified.atOffset(ZoneOffset.UTC)));
        HttpWagonTestCase.respond(exchange, HttpURLConnection.HTTP_OK, Files.readAllBytes(file.toPath()));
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

    private static byte[] list(File directory) throws IOException {
        StringBuilder page = new StringBuilder("<html><body>\n<a href=\"../\">../</a>\n");
        for (File file : directory.listFiles()) {
            String name = file.getName() + (file.isDirectory() ? "/" : "");
            page.append("<a href=\"")
                    .append(encode(name))
                    .append("\">")
                    .append(name)
                    .append("</a>\n");
        }
        return page.append("</body></html>\n").toString().getBytes(StandardCharsets.UTF_8);
    }

    private static String encode(String name) throws IOException {
        try {
            return new URI(null, null, "/" + name, null).toASCIIString().substring(1);
        } catch (URISyntaxException e) {
            throw new IOException("Cannot create a link to " + name, e);
        }
    }
}
