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

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class FileTestUtilsTest {
    @TempDir
    Path temp;

    @Test
    void createDirKeepsTargetOfLinkInExistingDirectory() throws Exception {
        Path file = Files.createFile(temp.resolve("file.txt"));
        Path directory = FileTestUtils.createDir("file-test-utils").toPath();
        Files.createDirectories(directory.resolve("sub/dir"));
        try {
            Files.createSymbolicLink(directory.resolve("link"), temp);
        } catch (IOException | UnsupportedOperationException e) {
            assumeTrue(false, "Symbolic links unavailable: " + e);
        }

        FileTestUtils.createDir("file-test-utils");

        assertEquals(0, directory.toFile().list().length);
        assertTrue(Files.exists(file));
    }
}
