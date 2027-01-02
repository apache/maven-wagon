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

import java.io.ByteArrayInputStream;
import java.net.InetSocketAddress;

import com.sun.net.httpserver.HttpServer;
import org.apache.maven.wagon.TransferFailedException;
import org.apache.maven.wagon.observers.ChecksumObserver;
import org.apache.maven.wagon.repository.Repository;
import org.apache.maven.wagon.shared.http.HttpConfiguration;
import org.apache.maven.wagon.shared.http.HttpMethodConfiguration;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class HttpWagonStreamLengthTest {
    @ParameterizedTest
    @ValueSource(strings = {"true", "false"})
    void readsOnlyTheDeclaredPartOfTheStream(String expectContinue) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try {
                while (exchange.getRequestBody().read() != -1) {
                    // Consume the whole upload before replying.
                }
                exchange.sendResponseHeaders(201, -1);
            } finally {
                exchange.close();
            }
        });
        HttpWagon wagon = new HttpWagon();
        wagon.setHttpConfiguration(expectContinue(expectContinue));
        ChecksumObserver observer = new ChecksumObserver();
        wagon.addTransferListener(observer);
        server.start();
        try {
            wagon.connect(new Repository(
                    "test", "http://127.0.0.1:" + server.getAddress().getPort()));
            ByteArrayInputStream input = new ByteArrayInputStream(new byte[] {1, 2, 3});
            wagon.putFromStream(input, "empty", 0, 0);
            assertEquals(3, input.available());
            wagon.putFromStream(input, "part", 2, 0);
            assertEquals(1, input.available());
            // MD5 of the bytes 1 and 2
            assertEquals("0cb988d042a7f28dd5fe2b55b3f5ac7a", observer.getActualChecksum());
            assertThrows(TransferFailedException.class, () -> wagon.putFromStream(input, "short", 2, 0));
        } finally {
            server.stop(0);
            wagon.disconnect();
        }
    }

    private static HttpConfiguration expectContinue(String value) {
        HttpMethodConfiguration parameters = new HttpMethodConfiguration();
        parameters.addParam("http.protocol.expect-continue", value);
        HttpConfiguration configuration = new HttpConfiguration();
        configuration.setAll(parameters);
        return configuration;
    }
}
