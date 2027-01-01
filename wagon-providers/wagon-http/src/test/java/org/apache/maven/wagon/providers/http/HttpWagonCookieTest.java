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

import java.io.ByteArrayOutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import com.sun.net.httpserver.HttpServer;
import org.apache.maven.wagon.repository.Repository;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class HttpWagonCookieTest {
    @Test
    void keepsCookiesForOneConnection() throws Exception {
        List<String> cookies = new CopyOnWriteArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            cookies.add(String.valueOf(exchange.getRequestHeaders().getFirst("Cookie")));
            exchange.getResponseHeaders().set("Set-Cookie", "session=1; Path=/");
            exchange.sendResponseHeaders(200, 1);
            exchange.getResponseBody().write(1);
            exchange.close();
        });
        server.start();
        try {
            Repository repository = new Repository(
                    "test", "http://127.0.0.1:" + server.getAddress().getPort());
            HttpWagon wagon = new HttpWagon();
            wagon.connect(repository);
            wagon.getToStream("file", new ByteArrayOutputStream());
            wagon.getToStream("file", new ByteArrayOutputStream());
            wagon.disconnect();
            HttpWagon other = new HttpWagon();
            other.connect(repository);
            other.getToStream("file", new ByteArrayOutputStream());
            other.disconnect();
        } finally {
            server.stop(0);
        }

        assertEquals(Arrays.asList("null", "session=1", "null"), cookies);
    }
}
