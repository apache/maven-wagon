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
package org.apache.maven.wagon.providers.ssh.external;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.apache.maven.wagon.CommandExecutionException;
import org.apache.maven.wagon.Streams;
import org.apache.maven.wagon.TransferFailedException;
import org.apache.maven.wagon.authentication.AuthenticationInfo;
import org.apache.maven.wagon.observers.Debug;
import org.apache.maven.wagon.repository.Repository;
import org.apache.maven.wagon.resource.Resource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link ScpExternalWagon} that do not require an active SSH daemon.
 */
public class ExternalScpWagonTest {
    @Test
    void stagesBesideTheTargetWhenTheDirectoryNeedsNoEscaping() {
        assertEquals("/repo/sub/", ScpExternalWagon.stagingDirectory("/repo/sub/a b"));
        assertEquals("", ScpExternalWagon.stagingDirectory("/my repo/a b"));
        assertEquals("", ScpExternalWagon.stagingDirectory("relative/a b"));
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void uploadsANameWithASpaceThroughTheTargetDirectory(@TempDir Path temp) throws Exception {
        List<String> commands = new ArrayList<>();
        ScpExternalWagon wagon = new ScpExternalWagon() {
            @Override
            public Streams executeCommand(String command, boolean ignoreFailures) {
                commands.add(command);
                return new Streams();
            }
        };
        // takes the arguments of scp and succeeds
        wagon.setScpExecutable("true");
        StringBuilder log = new StringBuilder();
        wagon.addSessionListener(new Debug() {
            @Override
            public void debug(String message) {
                log.append(message).append('\n');
            }
        });
        wagon.connect(new Repository("test", "scpexe://localhost/repo"), new AuthenticationInfo());

        wagon.put(Files.createFile(temp.resolve("source")).toFile(), "sub/a b");

        assertEquals(3, commands.size(), commands::toString);
        String staged = commands.get(2).substring("rm -f ".length());
        assertTrue(staged.startsWith("/repo/sub/wagon-"), staged);
        assertEquals("cp " + staged + " \"/repo/sub/a b\"", commands.get(1));
        assertTrue(log.toString().contains("source localhost:" + staged), log.toString());
    }

    @Test
    public void testIsPuTTY() {
        ScpExternalWagon wagon = new ScpExternalWagon();

        wagon.setSshExecutable("c:\\program files\\PuTTY\\plink.exe");
        assertTrue(wagon.isPuTTY());
        wagon.setSshExecutable("plink");
        assertTrue(wagon.isPuTTY());
        wagon.setSshExecutable("PLINK");
        assertTrue(wagon.isPuTTY());
        wagon.setSshExecutable("PlInK");
        assertTrue(wagon.isPuTTY());
        wagon.setSshExecutable("ssh");
        assertFalse(wagon.isPuTTY());

        wagon.setScpExecutable("c:\\program files\\PuTTY\\pscp.exe");
        assertTrue(wagon.isPuTTYSCP());
        wagon.setScpExecutable("pscp");
        assertTrue(wagon.isPuTTYSCP());
        wagon.setScpExecutable("PSCP");
        assertTrue(wagon.isPuTTYSCP());
        wagon.setScpExecutable("PsCp");
        assertTrue(wagon.isPuTTYSCP());
        wagon.setScpExecutable("scp");
        assertFalse(wagon.isPuTTYSCP());
    }

    @Test
    public void testBuildCommandLineWithRelativeFileWithoutParent() throws Exception {
        ScpExternalWagon wagon = new ScpExternalWagon();
        wagon.setScpExecutable("scp");
        wagon.connect(new Repository("test", "scpexe://localhost/tmp"), new AuthenticationInfo());
        File bareFile = new File("test-relative-file.jar");

        ProcessBuilder cl = wagon.buildCommandLine(new Resource("test-relative-file.jar"), bareFile, true);

        assertNotNull(cl.directory());
        assertEquals(
                bareFile.getAbsoluteFile().getParentFile().getAbsolutePath(),
                cl.directory().getAbsolutePath());
    }

    @Test
    public void testBuildCommandLineWithParentDirectory() throws Exception {
        ScpExternalWagon wagon = new ScpExternalWagon();
        wagon.setScpExecutable("scp");
        wagon.connect(new Repository("test", "scpexe://localhost/tmp"), new AuthenticationInfo());
        File fileWithParent = new File("target", "test-file.jar");

        ProcessBuilder cl = wagon.buildCommandLine(new Resource("test-file.jar"), fileWithParent, true);

        assertNotNull(cl.directory());
        assertEquals(
                fileWithParent.getParentFile().getAbsolutePath(), cl.directory().getAbsolutePath());
    }

    @Test
    void resolvesRelativeKeyBeforeChangingWorkingDirectory() throws Exception {
        // Only the path is inspected when building the command.
        File key = new File("pom.xml");
        AuthenticationInfo auth = new AuthenticationInfo();
        auth.setPrivateKey(key.getPath());
        ScpExternalWagon wagon = new ScpExternalWagon();
        wagon.connect(new Repository("test", "scpexe://localhost/tmp"), auth);

        ProcessBuilder command = wagon.buildCommandLine(new Resource("file"), new File("target", "file"), true);

        assertEquals("-i", command.command().get(1));
        assertEquals(key.getAbsolutePath(), command.command().get(2));
    }

    private static Process processWithOutput(InputStream output) {
        Process process = mock(Process.class);
        when(process.getOutputStream()).thenReturn(mock(OutputStream.class));
        when(process.getInputStream()).thenReturn(output);
        when(process.getErrorStream()).thenReturn(new ByteArrayInputStream(new byte[0]));
        return process;
    }

    @Test
    void decodesCharactersAcrossReadsAndClosesStdin() throws Exception {
        Charset charset = Charset.defaultCharset();
        String text = charset.newEncoder().canEncode('\u0141') ? "\u0141" : "a";
        Process process = processWithOutput(new ByteArrayInputStream(text.getBytes(charset)) {
            @Override
            public int read(byte[] buffer, int offset, int length) {
                return super.read(buffer, offset, Math.min(1, length));
            }
        });
        StringBuilder out = new StringBuilder();

        assertEquals(0, ScpExternalWagon.collectOutput(process, out, null));
        assertEquals(text + System.lineSeparator(), out.toString());
        verify(process.getOutputStream()).close();
    }

    @Test
    void terminatesChildOnInterruption() throws Exception {
        Process process = processWithOutput(new ByteArrayInputStream(new byte[0]));
        when(process.isAlive()).thenReturn(true);
        when(process.waitFor()).thenThrow(new InterruptedException());
        when(process.waitFor(1, TimeUnit.SECONDS)).thenReturn(true);

        assertThrows(InterruptedException.class, () -> ScpExternalWagon.collectOutput(process, null, null));
        verify(process).destroy();
        verify(process, never()).destroyForcibly();
    }

    @Test
    void forcesTerminationIfTheChildDoesNotStop() throws Exception {
        Process process = processWithOutput(new ByteArrayInputStream(new byte[0]));
        when(process.isAlive()).thenReturn(true);
        when(process.waitFor()).thenThrow(new InterruptedException());
        when(process.waitFor(1, TimeUnit.SECONDS)).thenReturn(false);

        assertThrows(InterruptedException.class, () -> ScpExternalWagon.collectOutput(process, null, null));
        verify(process).destroy();
        verify(process).destroyForcibly();
    }

    @Test
    void reportsReadFailure() throws Exception {
        Process process = processWithOutput(new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("read failed");
            }
        });

        when(process.isAlive()).thenReturn(true, false);
        when(process.waitFor(1, TimeUnit.SECONDS)).thenReturn(true);
        assertThrows(IOException.class, () -> ScpExternalWagon.collectOutput(process, null, null));
        verify(process, atLeastOnce()).destroy();
    }

    private static List<String> split(String line) {
        ProcessBuilder pb = new ProcessBuilder("exe");
        ScpExternalWagon.addLine(pb, line);
        return pb.command().subList(1, pb.command().size());
    }

    @Test
    void splitsOnSpaces() {
        assertEquals(Arrays.asList("-o", "A=b", "-v"), split("-o  A=b -v"));
    }

    @Test
    void quotesGroupArguments() {
        assertEquals(Arrays.asList("-o", "A B", "C D"), split("-o \"A B\" 'C D'"));
    }

    @Test
    void unclosedQuoteDiscardsTheEntireOptionLine() {
        assertTrue(split("-v -o \"A b").isEmpty());
        assertTrue(split("-v -o 'A b").isEmpty());
    }

    @Test
    void masksThePuttyPasswordInTheLoggedCommand() {
        ProcessBuilder command = new ProcessBuilder("plink", "-pw", "secret", "-batch", "host");

        assertEquals("plink -pw ***** -batch host", ScpExternalWagon.describe(command));
    }

    @Test
    void backslashIsOrdinary() {
        assertEquals(Arrays.asList("C:\\dir\\key"), split("C:\\dir\\key"));
    }

    @Test
    void nullAndEmptyAddNothing() {
        assertTrue(split(null).isEmpty());
        assertTrue(split("").isEmpty());
    }

    @Test
    void neverLogsThePuttyPassword() throws Exception {
        ScpExternalWagon wagon = new ScpExternalWagon() {
            @Override
            protected boolean isPuTTY() {
                return true;
            }

            @Override
            boolean isPuTTYSCP() {
                return true;
            }
        };
        StringBuilder log = new StringBuilder();
        wagon.addSessionListener(new Debug() {
            @Override
            public void debug(String message) {
                log.append(message).append('\n');
            }
        });
        AuthenticationInfo auth = new AuthenticationInfo();
        auth.setPassword("secret");
        wagon.connect(new Repository("test", "scpexe://localhost/tmp"), auth);

        // OpenSSH rejects the options of PuTTY, so both commands fail right after they are logged.
        assertThrows(CommandExecutionException.class, () -> wagon.executeCommand("true"));
        assertThrows(TransferFailedException.class, () -> wagon.get("file", new File("target", "file")));

        assertFalse(log.toString().contains("secret"), log.toString());
        assertEquals(3, log.toString().split(" -batch ").length, log.toString());
    }
}
