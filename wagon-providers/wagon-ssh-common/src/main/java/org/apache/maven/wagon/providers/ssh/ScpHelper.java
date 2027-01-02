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
package org.apache.maven.wagon.providers.ssh;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.FileVisitOption;
import java.nio.file.Files;
import java.nio.file.NotDirectoryException;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.apache.maven.wagon.CommandExecutionException;
import org.apache.maven.wagon.CommandExecutor;
import org.apache.maven.wagon.PathUtils;
import org.apache.maven.wagon.PermissionModeUtils;
import org.apache.maven.wagon.ResourceDoesNotExistException;
import org.apache.maven.wagon.Streams;
import org.apache.maven.wagon.TransferFailedException;
import org.apache.maven.wagon.Wagon;
import org.apache.maven.wagon.authentication.AuthenticationInfo;
import org.apache.maven.wagon.authorization.AuthorizationException;
import org.apache.maven.wagon.repository.Repository;
import org.apache.maven.wagon.repository.RepositoryPermissions;
import org.apache.maven.wagon.resource.Resource;

/**
 * Scp helper for general algorithms on ssh server.
 * See {@link #putDirectory(Wagon, File, String) putDirectory(...)} for more info on bulk directory upload.
 */
public class ScpHelper {
    public static final char PATH_SEPARATOR = '/';

    public static final int DEFAULT_SSH_PORT = 22;

    private final CommandExecutor executor;

    public ScpHelper(CommandExecutor executor) {
        this.executor = executor;
    }

    public static String getResourceDirectory(String resourceName) {
        String dir = PathUtils.dirname(resourceName);
        dir = dir.replace('\\', '/');
        return dir;
    }

    public static String getResourceFilename(String r) {
        String filename;
        if (r.lastIndexOf(PATH_SEPARATOR) > 0) {
            filename = r.substring(r.lastIndexOf(PATH_SEPARATOR) + 1);
        } else {
            filename = r;
        }
        return filename;
    }

    public static Resource getResource(String resourceName) {
        String r = resourceName.replace('\\', '/');
        return new Resource(r);
    }

    public static File getPrivateKey(AuthenticationInfo authenticationInfo) throws FileNotFoundException {
        // If user don't define a password, he want to use a private key
        File privateKey = null;
        if (authenticationInfo.getPassword() == null) {

            if (authenticationInfo.getPrivateKey() != null) {
                privateKey = new File(authenticationInfo.getPrivateKey());
                if (!privateKey.exists()) {
                    throw new FileNotFoundException("Private key '" + privateKey + "' not found");
                }
            } else {
                privateKey = findPrivateKey();
            }

            if (privateKey != null && privateKey.exists()) {
                if (authenticationInfo.getPassphrase() == null) {
                    authenticationInfo.setPassphrase("");
                }
            }
        }
        return privateKey;
    }

    /**
     * The default key files to look for, in order. Only the first one that exists is tried, so
     * <code>id_rsa</code> has to stay first: Wagon 3.5.3 uses it, and a server may know no other key.
     * <code>id_dsa</code> is not among them: OpenSSH no longer accepts DSA keys.
     */
    private static final String[] PRIVATE_KEY_NAMES = {"id_rsa", "id_ecdsa", "id_ed25519"};

    private static File findPrivateKey() {
        String privateKeyDirectory = System.getProperty("wagon.privateKeyDirectory");

        if (privateKeyDirectory == null) {
            privateKeyDirectory = System.getProperty("user.home");
        }

        for (String name : PRIVATE_KEY_NAMES) {
            File privateKey = new File(privateKeyDirectory, ".ssh/" + name);
            if (privateKey.exists()) {
                return privateKey;
            }
        }

        return null;
    }

    public static void createZip(List<String> files, File zipName, File basedir) throws IOException {
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(zipName))) {
            for (String file : files) {
                file = file.replace('\\', '/');

                writeZipEntry(zos, new File(basedir, file), file);
            }
        }
    }

    /**
     * Lists the files below {@code directory}, relative to it and separated by {@code /}. Links are followed, and a
     * link without a target is skipped.
     */
    static List<String> getFileNames(File sourceDirectory) throws IOException {
        if (!sourceDirectory.isDirectory()) {
            throw new NotDirectoryException(sourceDirectory.getPath());
        }
        Path directory = sourceDirectory.toPath();
        try (Stream<Path> paths = Files.walk(directory, FileVisitOption.FOLLOW_LINKS)) {
            return paths.filter(Files::isRegularFile)
                    .map(file -> directory.relativize(file).toString().replace(File.separatorChar, '/'))
                    .collect(Collectors.toList());
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
    }

    private static void writeZipEntry(ZipOutputStream jar, File source, String entryName) throws IOException {
        byte[] buffer = new byte[1024];

        int bytesRead;

        FileInputStream is = new FileInputStream(source);

        try {
            ZipEntry entry = new ZipEntry(entryName);

            jar.putNextEntry(entry);

            while ((bytesRead = is.read(buffer)) != -1) {
                jar.write(buffer, 0, bytesRead);
            }
        } finally {
            is.close();
        }
    }

    /**
     * Whether a name from a listing of the server is a file or directory name, and not a path to somewhere else.
     *
     * @param name the name, with a slash at the end for a directory
     * @return {@code false} for an empty name, {@code .}, {@code ..} and names with a path separator
     * @since 3.6.0
     */
    public static boolean isPlainName(String name) {
        String plain = name.endsWith("/") ? name.substring(0, name.length() - 1) : name;
        return !plain.isEmpty()
                && !plain.equals(".")
                && !plain.equals("..")
                && plain.indexOf('/') < 0
                && plain.indexOf('\\') < 0;
    }

    /**
     * Quotes a path for the POSIX shell that runs a remote command.
     *
     * @param path the path
     * @return the path in double quotes, or in single quotes if it has a character that is special in double quotes
     * @since 3.6.0
     */
    public static String quote(String path) {
        if (path.indexOf('\\') < 0 && path.indexOf('"') < 0 && path.indexOf('$') < 0 && path.indexOf('`') < 0) {
            return '"' + path + '"';
        }
        // Apache MINA SSHD removes the quotes of an scp path, but no backslashes
        return path.indexOf('\'') < 0 ? "'" + path + "'" : '"' + path.replaceAll("[\\\\\"$`]", "\\\\$0") + '"';
    }

    protected static String getPath(String basedir, String dir) {
        String path;
        path = basedir;
        if (!basedir.endsWith("/") && !dir.startsWith("/")) {
            path += "/";
        }
        path += dir;
        return path;
    }

    /**
     * Put a whole directory content, by transferring a unique zip file and uncompressing it
     * on the target ssh server with <code>unzip</code> command.
     */
    public void putDirectory(Wagon wagon, File sourceDirectory, String destinationDirectory)
            throws TransferFailedException, ResourceDoesNotExistException, AuthorizationException {
        Repository repository = wagon.getRepository();

        String basedir = repository.getBasedir();

        String destDir = destinationDirectory.replace('\\', '/');

        String path = getPath(basedir, destDir);
        try {
            createRemoteDirectories(path, repository.getPermissions());
        } catch (CommandExecutionException e) {
            throw new TransferFailedException("Error performing commands for file transfer", e);
        }

        File zipFile = null;
        try {
            List<String> files = getFileNames(sourceDirectory);

            // unzip reports an archive without entries as an error
            if (!files.isEmpty()) {
                zipFile = File.createTempFile("wagon", ".zip");
                zipFile.deleteOnExit();

                createZip(files, zipFile, sourceDirectory);
            }
        } catch (IOException e) {
            throw new TransferFailedException("Unable to create ZIP archive of directory", e);
        }

        if (zipFile != null) {
            wagon.put(zipFile, getPath(destDir, zipFile.getName()));
        }

        try {
            if (zipFile != null) {
                extract(path, zipFile.getName(), repository.getPermissions());

                zipFile.delete();
            }

            RepositoryPermissions permissions = repository.getPermissions();

            if (permissions != null && permissions.getGroup() != null) {
                executor.executeCommand("chgrp -Rf " + permissions.getGroup() + " " + quote(path));
            }

            if (permissions != null && permissions.getFileMode() != null) {
                executor.executeCommand("chmod -Rf " + permissions.getFileMode() + " " + quote(path));
            }
        } catch (CommandExecutionException e) {
            throw new TransferFailedException("Error performing commands for file transfer", e);
        }
    }

    /**
     * Extracts an archive on the server and removes it, also after a failure. These are two commands, because the login
     * shells of users do not agree on how to keep the exit status of the first one.
     */
    private void extract(String path, String zipName, RepositoryPermissions permissions)
            throws CommandExecutionException {
        String removeCommand = "rm -f " + quote(getPath(path, zipName));
        try {
            // After a write error unzip asks whether to continue, and nobody can answer
            executor.executeCommand(getUmaskCommand(permissions) + "cd " + quote(path) + " && unzip -q -o "
                    + quote(zipName) + " < /dev/null");
        } catch (CommandExecutionException e) {
            try {
                executor.executeCommand(removeCommand);
            } catch (CommandExecutionException suppressed) {
                e.addSuppressed(suppressed);
            }
            throw e;
        }
        executor.executeCommand(removeCommand);
    }

    public List<String> getFileList(String destinationDirectory, Repository repository)
            throws TransferFailedException, ResourceDoesNotExistException, AuthorizationException {
        try {
            String path = getPath(repository.getBasedir(), destinationDirectory);
            Streams streams = executor.executeCommand("ls -FlA " + quote(path), false);

            List<String> files = new LSParser().parseFiles(streams.getOut());
            files.removeIf(file -> !isPlainName(file));
            return files;
        } catch (CommandExecutionException e) {
            if (e.getMessage().trim().endsWith("No such file or directory")) {
                throw new ResourceDoesNotExistException(e.getMessage().trim(), e);
            } else if (e.getMessage().trim().endsWith("Not a directory")) {
                throw new ResourceDoesNotExistException(e.getMessage().trim(), e);
            } else {
                throw new TransferFailedException("Error performing file listing.", e);
            }
        }
    }

    public boolean resourceExists(String resourceName, Repository repository)
            throws TransferFailedException, AuthorizationException {
        try {
            String path = getPath(repository.getBasedir(), resourceName);
            executor.executeCommand("ls " + quote(path));

            // Parsing of output not really needed as a failed ls results in a
            // CommandExecutionException on the 'ls' command.

            return true;
        } catch (CommandExecutionException e) {
            // Error?  Then the 'ls' command failed.  No such file found.
            return false;
        }
    }

    public void createRemoteDirectories(String path, RepositoryPermissions permissions)
            throws CommandExecutionException {
        executor.executeCommand(getUmaskCommand(permissions) + "mkdir -p " + quote(path));
    }

    /**
     * A umask is valid only for the command line that sets it, because the server starts a shell for each one.
     */
    private static String getUmaskCommand(RepositoryPermissions permissions) {
        return permissions == null || permissions.getDirectoryMode() == null
                ? ""
                : "umask " + PermissionModeUtils.getUserMaskFor(permissions.getDirectoryMode()) + "; ";
    }
}
