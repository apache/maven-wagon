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
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;

import org.apache.sshd.common.util.io.IoUtils;
import org.apache.sshd.server.Environment;
import org.apache.sshd.server.ExitCallback;
import org.apache.sshd.server.channel.ChannelSession;
import org.apache.sshd.server.command.Command;

/**
 * @author Olivier Lamy
 */
public class ShellCommand implements Command {
    protected static final int OK = 0;

    protected static final int WARNING = 1;

    protected static final int ERROR = 2;

    private InputStream in;

    private OutputStream out;

    private OutputStream err;

    private ExitCallback callback;

    private Thread thread;

    private String commandLine;

    public ShellCommand(String commandLine) {
        this.commandLine = commandLine;
    }

    public void setInputStream(InputStream in) {
        this.in = in;
    }

    public void setOutputStream(OutputStream out) {
        this.out = out;
    }

    public void setErrorStream(OutputStream err) {
        this.err = err;
    }

    public void setExitCallback(ExitCallback callback) {
        this.callback = callback;
    }

    /** @deprecated Use {@link #start(ChannelSession, Environment)} with the current SSHD session. */
    @Deprecated
    public void start(Environment env) throws IOException {
        start(null, env);
    }

    public void start(ChannelSession channel, Environment env) throws IOException {
        File tmpFile = File.createTempFile("wagon", "test-sh");
        tmpFile.deleteOnExit();
        File errFile = File.createTempFile("wagon", "test-err");
        errFile.deleteOnExit();
        int exitValue = 0;
        byte[] stdout = new byte[0];
        byte[] stderr = new byte[0];
        try {
            // hackish default commandline tools do not support ; or && so write a file with the script
            // and "/bin/sh -e " + tmpFile.getPath();
            Files.write(tmpFile.toPath(), commandLine.getBytes());

            // stderr goes to a file, so that neither stream can block the process while the other one is read
            Process process = new ProcessBuilder("/bin/sh", tmpFile.getPath())
                    .redirectError(errFile)
                    .start();
            stdout = IoUtils.toByteArray(process.getInputStream());
            exitValue = process.waitFor();
            stderr = Files.readAllBytes(errFile.toPath());
            System.out.println("exit value " + exitValue);
        } catch (Exception e) {
            exitValue = ERROR;
            e.printStackTrace();
        } finally {
            deleteQuietly(tmpFile);
            deleteQuietly(errFile);
            if (exitValue != 0) {
                err.write(stderr);
                err.write('\n');
                err.flush();
                callback.onExit(exitValue, new String(stderr));
            } else {
                out.write(stdout);
                out.write('\n');
                out.flush();
                callback.onExit(exitValue, new String(stdout));
            }
        }
    }

    /** @deprecated Use {@link #destroy(ChannelSession)} with the current SSHD session. */
    @Deprecated
    public void destroy() {}

    public void destroy(ChannelSession channel) throws Exception {
        destroy();
    }

    private void deleteQuietly(File f) {

        try {
            f.delete();
        } catch (Exception e) {
            // ignore
        }
    }
}
