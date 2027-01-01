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
package org.apache.maven.wagon.providers.ssh.jsch;

import java.io.IOException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ScpWagonHeaderTest {
    @Test
    void readsTheHeaders() throws IOException {
        assertEquals(1183828267, ScpWagon.parseNumber(ScpWagon.TIME_HEADER, "1183828267 0 1183828267 0"));
        assertEquals(-5, ScpWagon.parseNumber(ScpWagon.TIME_HEADER, "-5 0 -5 0"));
        assertEquals(5_000_000_000L, ScpWagon.parseNumber(ScpWagon.FILE_HEADER, "0644 5000000000 a file"));
        assertEquals(0, ScpWagon.parseNumber(ScpWagon.FILE_HEADER, "00644 0 file"));
        // each byte of the name is one character here, and some of these are line separators
        assertEquals(1, ScpWagon.parseNumber(ScpWagon.FILE_HEADER, "0644 1 \u00c3\u0085"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "0644", "0644 1", "0644 -1 file", "0644 x file", "0644 99999999999999999999 file"})
    void rejectsAnInvalidFileHeader(String header) {
        assertThrows(IOException.class, () -> ScpWagon.parseNumber(ScpWagon.FILE_HEADER, header));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "x 0 0 0", "- 0 0 0"})
    void rejectsAnInvalidTimeHeader(String header) {
        assertThrows(IOException.class, () -> ScpWagon.parseNumber(ScpWagon.TIME_HEADER, header));
    }
}
