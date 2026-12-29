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

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.Files;
import java.nio.file.Path;

import com.sun.net.httpserver.HttpServer;
import org.apache.hc.client5.http.classic.methods.HttpUriRequest;
import org.apache.hc.client5.http.impl.classic.CloseableHttpResponse;
import org.apache.hc.core5.http.HttpException;
import org.apache.maven.wagon.repository.Repository;
import org.apache.maven.wagon.resource.Resource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * @author Olivier Lamy
 */
public class HugeFileDownloadTest {
    private static final long LARGE_SIZE = (1L << 31) + 1024;
    private static final int TRAILER = 0x12345678;

    @TempDir
    Path tempDir;

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void download(boolean fixedLength) throws Exception {
        // Use -Plarge-downloads to exercise both HTTP framing modes beyond 2 GiB.
        long size = Boolean.getBoolean("wagon.test.largeDownloads") ? LARGE_SIZE : 1024 * 1024;
        download(new HttpWagon(), fixedLength, size);
    }

    @Test
    void parseLargeContentLength() throws Exception {
        HttpWagon wagon = new HttpWagon() {
            @Override
            protected CloseableHttpResponse execute(HttpUriRequest request) throws HttpException, IOException {
                CloseableHttpResponse response = super.execute(request);
                // Change only the metadata seen by Wagon, after HttpClient has framed the small entity.
                response.setHeader("Content-Length", Long.toString(LARGE_SIZE));
                return response;
            }

            @Override
            protected void finishGetTransfer(Resource resource, InputStream input, OutputStream output) {
                assertEquals(LARGE_SIZE, resource.getContentLength());
            }
        };
        download(wagon, true, 1024);
    }

    private void download(HttpWagon wagon, boolean fixedLength, long size) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            // a length of 0 stands for chunks
            exchange.sendResponseHeaders(HttpURLConnection.HTTP_OK, fixedLength ? size : 0);
            OutputStream out = exchange.getResponseBody();
            byte[] block = new byte[64 * 1024];
            long remaining = size - Integer.BYTES;
            while (remaining > 0) {
                int count = (int) Math.min(remaining, block.length);
                out.write(block, 0, count);
                remaining -= count;
            }
            out.write(ByteBuffer.allocate(Integer.BYTES).putInt(TRAILER).array());
            exchange.close();
        });

        Path target = tempDir.resolve("download.bin");
        try {
            server.start();
            wagon.connect(new Repository(
                    "id", "http://127.0.0.1:" + server.getAddress().getPort()));
            try {
                wagon.get("download.bin", target.toFile());
            } finally {
                wagon.disconnect();
            }
        } finally {
            server.stop(0);
        }

        assertEquals(size, Files.size(target));
        try (SeekableByteChannel channel = Files.newByteChannel(target)) {
            channel.position(size - Integer.BYTES);
            DataInputStream in = new DataInputStream(Channels.newInputStream(channel));
            assertEquals(TRAILER, in.readInt());
        }
    }
}
