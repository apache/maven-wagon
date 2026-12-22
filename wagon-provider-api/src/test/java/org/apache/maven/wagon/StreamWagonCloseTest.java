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
package org.apache.maven.wagon;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import org.apache.maven.wagon.repository.Repository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

class StreamWagonCloseTest {
    private final StreamWagon wagon = new StreamWagon() {
        @Override
        public void fillInputData(InputData inputData) {
            inputData.setInputStream(new ByteArrayInputStream("content".getBytes(StandardCharsets.UTF_8)) {
                @Override
                public void close() throws IOException {
                    throw new IOException("close failed");
                }
            });
        }

        @Override
        public void fillOutputData(OutputData outputData) {}

        @Override
        public void openConnectionInternal() {}

        @Override
        public void closeConnection() {}
    };

    @BeforeEach
    void connect() throws Exception {
        wagon.connect(new Repository("test", "http://localhost"));
    }

    @Test
    void getFailsWhenTheInputCannotBeClosed(@TempDir Path directory) {
        File destination = directory.resolve("destination").toFile();

        assertThrows(TransferFailedException.class, () -> wagon.get("resource", destination));
        assertFalse(destination.exists());
    }

    @Test
    void getToStreamFailsWhenTheInputCannotBeClosed() {
        assertThrows(TransferFailedException.class, () -> wagon.getToStream("resource", new ByteArrayOutputStream()));
    }
}
