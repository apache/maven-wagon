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
package org.apache.maven.wagon.providers.file;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.FileSystemLoopException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.maven.wagon.ConnectionException;
import org.apache.maven.wagon.FileTestUtils;
import org.apache.maven.wagon.StreamingWagonTestCase;
import org.apache.maven.wagon.TransferFailedException;
import org.apache.maven.wagon.Wagon;
import org.apache.maven.wagon.authentication.AuthenticationException;
import org.apache.maven.wagon.repository.Repository;
import org.apache.maven.wagon.resource.Resource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * @author <a href="michal.maczka@dimatics.com">Michal Maczka</a>
 *
 */
public class FileWagonTest extends StreamingWagonTestCase {
    protected String getProtocol() {
        return "file";
    }

    protected String getTestRepositoryUrl() throws IOException {
        File file = FileTestUtils.createUniqueDir(getName() + ".file-repository.");

        return file.toPath().toUri().toASCIIString();
    }

    /**
     * This test is introduced to allow for null file wagons.
     * Which is used heavily in the maven component ITs.
     *
     * @throws ConnectionException
     * @throws AuthenticationException
     */
    @Test
    public void testNullFileWagon() throws ConnectionException, AuthenticationException {
        Wagon wagon = new FileWagon();
        Resource resource = new Resource();
        resource.setContentLength(100000);
        Repository repository = new Repository();
        wagon.connect(repository);
        wagon.disconnect();
    }

    protected long getExpectedLastModifiedOnGet(Repository repository, Resource resource) {
        return new File(repository.getBasedir(), resource.getName()).lastModified();
    }

    @Test
    public void testResourceExists() throws Exception {
        String url = new File(getBasedir()).toPath().toUri().toASCIIString();

        Wagon wagon = new FileWagon();
        Repository repository = new Repository("someID", url);
        wagon.connect(repository);

        assertTrue(wagon.resourceExists("target"));
        assertTrue(wagon.resourceExists("target/"));
        assertTrue(wagon.resourceExists("pom.xml"));

        assertFalse(wagon.resourceExists("pom.xml/"));

        wagon.disconnect();
    }

    @Test
    public void emptyUploadCreatesOrReplacesTheFile(@TempDir Path temp) throws Exception {
        Path source = Files.createFile(temp.resolve("source"));
        Path target = Files.createDirectory(temp.resolve("target"));
        Files.write(target.resolve("old"), new byte[] {1, 2, 3});
        FileWagon wagon = new FileWagon();
        wagon.connect(new Repository("file", target.toUri().toASCIIString()));

        wagon.put(source.toFile(), "new");
        wagon.put(source.toFile(), "old");
        wagon.putFromStream(new ByteArrayInputStream(new byte[0]), "stream");
        wagon.disconnect();

        assertEquals(0, Files.size(target.resolve("new")));
        assertEquals(0, Files.size(target.resolve("old")));
        assertEquals(0, Files.size(target.resolve("stream")));
    }

    @Test
    public void failedUploadCreatesNoFile(@TempDir Path temp) throws Exception {
        InputStream failing = new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("read failed");
            }
        };
        FileWagon wagon = new FileWagon();
        wagon.connect(new Repository("file", temp.toUri().toASCIIString()));

        assertThrows(TransferFailedException.class, () -> wagon.putFromStream(failing, "file"));
        wagon.disconnect();

        assertFalse(Files.exists(temp.resolve("file")));
    }

    @Test
    public void copyDirectoryOverwritesFilesAndIncludesEmptyDirectories(@TempDir Path temp) throws Exception {
        Path source = Files.createDirectory(temp.resolve("source"));
        Files.createDirectories(source.resolve("nested/empty"));
        byte[] content = {1, 2, 3};
        Files.write(source.resolve("nested/file"), content);
        Path target = Files.createDirectory(temp.resolve("target"));
        Files.createDirectory(target.resolve("nested"));
        Files.createFile(target.resolve("nested/file"));

        copyDirectory(source, target);

        assertArrayEquals(content, Files.readAllBytes(target.resolve("nested/file")));
        assertTrue(Files.isDirectory(target.resolve("nested/empty")));
    }

    @Test
    public void skipNestedDestinationWithDifferentSpelling(@TempDir Path temp) throws Exception {
        Files.createFile(temp.resolve("file"));
        Path target = temp.resolve("out");
        copyDirectory(temp.resolve("."), target);
        assertTrue(Files.isRegularFile(target.resolve("file")));
        assertFalse(Files.exists(target.resolve("out")));
    }

    @Test
    public void rejectSameDirectory(@TempDir Path temp) {
        assertThrows(TransferFailedException.class, () -> copyDirectory(temp.resolve("."), temp));
    }

    @Test
    public void rejectFileInPlaceOfEmptyDirectory(@TempDir Path temp) throws Exception {
        Path source = Files.createDirectory(temp.resolve("source"));
        Files.createDirectory(source.resolve("empty"));
        Path target = Files.createDirectory(temp.resolve("target"));
        Files.createFile(target.resolve("empty"));
        assertThrows(TransferFailedException.class, () -> copyDirectory(source, target));
        assertTrue(Files.isRegularFile(target.resolve("empty")));
    }

    @Test
    public void rejectDirectoryLinkCycle(@TempDir Path temp) throws Exception {
        Path source = Files.createDirectory(temp.resolve("source"));
        try {
            Files.createSymbolicLink(source.resolve("loop"), source);
        } catch (IOException | UnsupportedOperationException e) {
            assumeTrue(false, "Cannot create symbolic links: " + e);
        }
        TransferFailedException failure =
                assertThrows(TransferFailedException.class, () -> copyDirectory(source, temp.resolve("target")));
        assertTrue(failure.getCause() instanceof FileSystemLoopException);
    }

    private static void copyDirectory(Path source, Path target) throws Exception {
        Files.createDirectories(target);
        Wagon wagon = new FileWagon();
        wagon.connect(new Repository("file", target.toUri().toASCIIString()));
        try {
            wagon.putDirectory(source.toFile(), ".");
        } finally {
            wagon.disconnect();
        }
    }
}
