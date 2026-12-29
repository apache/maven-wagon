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

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/**
 * Answers a request for {@code /401} with this status and {@link #MESSAGE} as the reason phrase, which the server of
 * the JDK cannot change.
 */
class ErrorWithMessageServer implements AutoCloseable {
    static final String MESSAGE = "it sucks!";

    private final ServerSocket serverSocket;

    ErrorWithMessageServer() throws IOException {
        serverSocket = new ServerSocket(0, 50, InetAddress.getByName("localhost"));
        Thread thread = new Thread(this::answerRequests, "error-with-message-server");
        thread.setDaemon(true);
        thread.start();
    }

    int getPort() {
        return serverSocket.getLocalPort();
    }

    private void answerRequests() {
        while (!serverSocket.isClosed()) {
            try (Socket socket = serverSocket.accept();
                    BufferedReader request = new BufferedReader(
                            new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII))) {
                String requestLine = request.readLine();
                String line = requestLine;
                while (line != null && !line.isEmpty()) {
                    line = request.readLine();
                }
                if (requestLine != null) {
                    String status = requestLine.split(" ")[1].substring(1);
                    String response =
                            "HTTP/1.1 " + status + " " + MESSAGE + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n";
                    socket.getOutputStream().write(response.getBytes(StandardCharsets.US_ASCII));
                }
            } catch (IOException e) {
                // the test closed the server or the client closed the connection
            }
        }
    }

    @Override
    public void close() throws IOException {
        serverSocket.close();
    }
}
