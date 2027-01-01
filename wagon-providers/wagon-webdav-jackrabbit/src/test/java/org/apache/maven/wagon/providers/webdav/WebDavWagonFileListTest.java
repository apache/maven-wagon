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

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

import com.sun.net.httpserver.HttpServer;
import org.apache.maven.wagon.repository.Repository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static java.util.Collections.singletonList;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Drives {@link WebDavWagon#getFileList} with scripted responses, because the order and the spelling of the entries
 * are up to the server.
 */
class WebDavWagonFileListTest {

    private HttpServer server;

    private String[] hrefs;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            boolean self = "0".equals(exchange.getRequestHeaders().getFirst("Depth"));
            byte[] body =
                    multiStatus(self ? new String[] {exchange.getRequestURI().getRawPath()} : hrefs);
            exchange.sendResponseHeaders(207, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @ParameterizedTest
    @CsvSource({"ab, ab", "a+b, a+b", "a%2Bb, a+b", "a%20b, a b", "caf%C3%A9, caf\u00e9"})
    void decodesNamesAsUriPath(String href, String name) throws Exception {
        assertEquals(singletonList(name), list("dir", "/repo/dir/", "/repo/dir/" + href));
        assertEquals(singletonList(name + "/"), list("dir", "/repo/dir/", "/repo/dir/" + href + "/"));
    }

    @Test
    void omitsTheRequestedDirectoryWhereverItIsListed() throws Exception {
        List<String> expected = Arrays.asList("sub/", "file");

        assertEquals(expected, list("dir", "/repo/dir/", "/repo/dir/sub/", "/repo/dir/file"));
        assertEquals(expected, list("dir", "/repo/dir/sub/", "/repo/dir/", "/repo/dir/file"));
        assertEquals(expected, list("dir", "/repo/dir/sub/", "/repo/dir/file", "/repo/dir/"));
    }

    @ParameterizedTest
    @CsvSource({
        "dir, /repo/dir",
        "dir/, /repo/dir/",
        "./dir, /repo/dir/",
        "a+b, /repo/a%2Bb/",
        "a%2Bb, /repo/a+b/",
        "'', /repo/",
        "dir, http://other.example/repo/dir/"
    })
    void recognizesOtherSpellingsOfTheRequestedDirectory(String directory, String self) throws Exception {
        String parent = self.endsWith("/") ? self : self + "/";

        assertEquals(singletonList("sub/"), list(directory, parent + "sub/", self));
    }

    @Test
    void omitsTheRequestedDirectoryWhenTheServerUsesAnotherPath() throws Exception {
        // a reverse proxy can publish /internal/dir/ as /repo/dir/ without rewriting the response
        assertEquals(singletonList("sub/"), list("dir", "/internal/dir/", "/internal/dir/sub/"));
        assertEquals(singletonList("sub/"), list("dir", "/internal/dir/sub/", "/internal/dir/"));
        assertEquals(
                Arrays.asList("file", "sub/"),
                list("dir", "/internal/dir/file", "/internal/dir/", "/internal/dir/sub/"));
    }

    @Test
    void keepsAnEntryThatOnlyLooksLikeTheRequestedDirectory() throws Exception {
        // the proxy publishes / as /repo/, and the directory has a member with the same name
        assertEquals(Arrays.asList("repo/", "file"), list("", "/", "/repo/", "/file"));
        assertEquals(Arrays.asList("dir/", "file"), list("dir", "/repo/", "/repo/dir/", "/repo/file"));
    }

    @Test
    void omitsNamesThatLeaveTheDirectory() throws Exception {
        assertEquals(
                singletonList("file"),
                list("dir", "/repo/dir/", "/repo/dir/file", "/repo/dir/../", "/repo/dir/..", "/repo/dir/..%5Cfile"));
    }

    private List<String> list(String directory, String... entries) throws Exception {
        hrefs = entries;
        WebDavWagon wagon = new WebDavWagon();
        wagon.connect(new Repository(
                "test",
                "dav:http://" + server.getAddress().getAddress().getHostAddress() + ":"
                        + server.getAddress().getPort() + "/repo"));
        try {
            return wagon.getFileList(directory);
        } finally {
            wagon.disconnect();
        }
    }

    private static byte[] multiStatus(String... hrefs) {
        StringBuilder xml = new StringBuilder("<D:multistatus xmlns:D=\"DAV:\">");
        for (String href : hrefs) {
            xml.append("<D:response><D:href>").append(href).append("</D:href><D:propstat><D:prop>");
            if (href.endsWith("/") || hrefs.length == 1) {
                xml.append("<D:resourcetype><D:collection/></D:resourcetype>");
            }
            xml.append("</D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response>");
        }
        return xml.append("</D:multistatus>").toString().getBytes(StandardCharsets.UTF_8);
    }
}
