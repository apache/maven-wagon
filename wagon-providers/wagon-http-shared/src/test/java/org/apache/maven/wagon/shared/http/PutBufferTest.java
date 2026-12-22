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
package org.apache.maven.wagon.shared.http;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.hc.client5.http.classic.methods.HttpUriRequest;
import org.apache.hc.client5.http.impl.classic.CloseableHttpResponse;
import org.apache.maven.wagon.OutputData;
import org.apache.maven.wagon.TransferFailedException;
import org.apache.maven.wagon.repository.Repository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PutBufferTest {
    @TempDir
    Path directory;

    private final AbstractHttpClientWagon wagon = new AbstractHttpClientWagon() {
        @Override
        public void fillOutputData(OutputData data) {}

        @Override
        Path createPutBuffer() throws IOException {
            return Files.createFile(directory.resolve("body"));
        }

        @Override
        protected CloseableHttpResponse execute(HttpUriRequest request) throws IOException {
            assertTrue(Files.exists(directory.resolve("body")));
            throw new IOException("send failed");
        }
    };

    @Test
    void deletesIncompleteBuffer() throws Exception {
        checkFailure(
                new InputStream() {
                    @Override
                    public int read() throws IOException {
                        throw new IOException("read failed");
                    }
                },
                "read failed");
    }

    @Test
    void deletesBufferWhenRequestFails() throws Exception {
        checkFailure(new ByteArrayInputStream(new byte[] {1}), "send failed");
    }

    private void checkFailure(InputStream input, String expected) throws Exception {
        wagon.connect(new Repository("test", "http://localhost/"));
        try {
            TransferFailedException failure =
                    assertThrows(TransferFailedException.class, () -> wagon.putFromStream(input, "item"));
            assertEquals(expected, failure.getCause().getMessage());
            assertFalse(Files.exists(directory.resolve("body")));
        } finally {
            wagon.disconnect();
        }
    }
}
