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

import javax.inject.Named;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

import org.apache.maven.wagon.ConnectionException;
import org.apache.maven.wagon.InputData;
import org.apache.maven.wagon.LazyFileOutputStream;
import org.apache.maven.wagon.OutputData;
import org.apache.maven.wagon.ResourceDoesNotExistException;
import org.apache.maven.wagon.StreamWagon;
import org.apache.maven.wagon.TransferFailedException;
import org.apache.maven.wagon.authorization.AuthorizationException;
import org.apache.maven.wagon.events.TransferEvent;
import org.apache.maven.wagon.resource.Resource;

/**
 * Wagon Provider for Local File System
 *
 * @author <a href="michal.maczka@dimatics.com">Michal Maczka</a>
 *
 */
@Named("file")
public class FileWagon extends StreamWagon {
    public void fillInputData(InputData inputData) throws TransferFailedException, ResourceDoesNotExistException {
        if (getRepository().getBasedir() == null) {
            throw new TransferFailedException("Unable to operate with a null basedir.");
        }

        Resource resource = inputData.getResource();

        File file = new File(getRepository().getBasedir(), resource.getName());

        if (!file.exists()) {
            throw new ResourceDoesNotExistException("File: " + file + " does not exist");
        }

        try {
            InputStream in = new BufferedInputStream(new FileInputStream(file));

            inputData.setInputStream(in);

            resource.setContentLength(file.length());

            resource.setLastModified(file.lastModified());
        } catch (FileNotFoundException e) {
            throw new TransferFailedException("Could not read from file: " + file.getAbsolutePath(), e);
        }
    }

    public void fillOutputData(OutputData outputData) throws TransferFailedException {
        if (getRepository().getBasedir() == null) {
            throw new TransferFailedException("Unable to operate with a null basedir.");
        }

        Resource resource = outputData.getResource();

        File file = new File(getRepository().getBasedir(), resource.getName());

        createParentDirectories(file);

        outputData.setOutputStream(new LazyFileOutputStream(file));
    }

    @Override
    protected void finishPutTransfer(Resource resource, InputStream input, OutputStream output)
            throws TransferFailedException, AuthorizationException, ResourceDoesNotExistException {
        try {
            // the stream creates the file with the first write, which an empty source never gets to
            output.write(new byte[0]);
        } catch (IOException e) {
            fireTransferError(resource, e, TransferEvent.REQUEST_PUT);

            throw new TransferFailedException("Could not create file for: " + resource.getName(), e);
        }
    }

    protected void openConnectionInternal() throws ConnectionException {
        if (getRepository() == null) {
            throw new ConnectionException("Unable to operate with a null repository.");
        }

        if (getRepository().getBasedir() == null) {
            // This condition is possible when using wagon-file under integration testing conditions.
            fireSessionDebug("Using a null basedir.");
            return;
        }

        // Check the File repository exists
        File basedir = new File(getRepository().getBasedir());
        if (!basedir.exists()) {
            if (!basedir.mkdirs()) {
                throw new ConnectionException(
                        "Repository path " + basedir + " does not exist," + " and cannot be created.");
            }
        }

        if (!basedir.canRead()) {
            throw new ConnectionException("Repository path " + basedir + " cannot be read");
        }
    }

    public void closeConnection() {}

    public boolean supportsDirectoryCopy() {
        // TODO: should we test for null basedir here?
        return true;
    }

    public void putDirectory(File sourceDirectory, String destinationDirectory)
            throws TransferFailedException, ResourceDoesNotExistException, AuthorizationException {
        if (getRepository().getBasedir() == null) {
            throw new TransferFailedException("Unable to putDirectory() with a null basedir.");
        }

        if (sourceDirectory == null) {
            throw new TransferFailedException("Source directory cannot be null.");
        }

        File path = resolveDestinationPath(destinationDirectory);
        try {
            // Resolve "." before creating the destination on HP-UX (WAGON-30, WAGON-33).
            Path destination;
            try {
                destination = path.getCanonicalFile().toPath();
            } catch (IOException e) {
                destination = path.toPath();
            }
            Files.createDirectories(destination);
            copyDirectoryStructure(sourceDirectory.toPath(), destination);
        } catch (IOException e) {
            throw new TransferFailedException("Error copying directory structure to " + path, e);
        }
    }

    private static void copyDirectoryStructure(Path source, Path destination) throws IOException {
        if (!Files.exists(source)) {
            throw new IOException("Source directory does not exist: " + source);
        }
        if (!Files.isDirectory(source)) {
            throw new IOException("Source is not a directory: " + source);
        }
        if (Files.isSameFile(source, destination)) {
            throw new IOException("Source and destination are the same directory: " + source);
        }

        // Follow links as FileUtils did. The walker reports ancestor cycles as IO failures.
        Files.walkFileTree(
                source, EnumSet.of(FileVisitOption.FOLLOW_LINKS), Integer.MAX_VALUE, new SimpleFileVisitor<Path>() {
                    @Override
                    public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                        if (Files.isSameFile(dir, destination)) {
                            return FileVisitResult.SKIP_SUBTREE;
                        }
                        Files.createDirectories(destination.resolve(source.relativize(dir)));
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                        if (!attrs.isRegularFile()) {
                            throw new IOException("Unknown file type: " + file);
                        }
                        Path target = destination.resolve(source.relativize(file));
                        if (Files.exists(target) && Files.isSameFile(file, target)) {
                            return FileVisitResult.CONTINUE;
                        }
                        Files.copy(
                                file, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);
                        if (Files.size(file) != Files.size(target)) {
                            throw new IOException("Failed to copy full contents from " + file + " to " + target);
                        }
                        return FileVisitResult.CONTINUE;
                    }
                });
    }

    private File resolveDestinationPath(String destinationPath) {
        String basedir = getRepository().getBasedir();

        destinationPath = destinationPath.replace("\\", "/");

        File path;

        if (destinationPath.equals(".")) {
            path = new File(basedir);
        } else {
            path = new File(basedir, destinationPath);
        }

        return path;
    }

    public List<String> getFileList(String destinationDirectory)
            throws TransferFailedException, ResourceDoesNotExistException, AuthorizationException {
        if (getRepository().getBasedir() == null) {
            throw new TransferFailedException("Unable to getFileList() with a null basedir.");
        }

        File path = resolveDestinationPath(destinationDirectory);

        if (!path.exists()) {
            throw new ResourceDoesNotExistException("Directory does not exist: " + destinationDirectory);
        }

        if (!path.isDirectory()) {
            throw new ResourceDoesNotExistException("Path is not a directory: " + destinationDirectory);
        }

        File[] files = path.listFiles();

        List<String> list = new ArrayList<>(files.length);
        for (File file : files) {
            String name = file.getName();
            if (file.isDirectory() && !name.endsWith("/")) {
                name += "/";
            }
            list.add(name);
        }
        return list;
    }

    public boolean resourceExists(String resourceName) throws TransferFailedException, AuthorizationException {
        if (getRepository().getBasedir() == null) {
            throw new TransferFailedException("Unable to getFileList() with a null basedir.");
        }

        File file = resolveDestinationPath(resourceName);

        if (resourceName.endsWith("/")) {
            return file.isDirectory();
        }

        return file.exists();
    }
}
