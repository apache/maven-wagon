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

import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import java.io.File;

import org.apache.maven.wagon.repository.Repository;
import org.eclipse.jetty.servlet.ServletHolder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * HTTP requires the date of a request in the form {@code Sun, 06 Nov 1994 08:49:37 GMT}. A server ignores a date that
 * it does not understand, and sends the whole file.
 */
class HttpWagonIfModifiedSinceTest extends HttpWagonHttpServerTestCase {
    @TempDir
    private File directory;

    private volatile String ifModifiedSince;

    @Test
    void dateHasTheFormatOfHttp() throws Exception {
        context.addServlet(new ServletHolder(new NotModifiedServlet()), "/*");
        startServer();
        HttpWagon wagon = new HttpWagon();
        try {
            wagon.connect(new Repository("test", "http://localhost:" + getPort()));

            assertFalse(wagon.getIfNewer("resource", new File(directory, "resource"), 784111777000L));
        } finally {
            wagon.disconnect();
            stopServer();
        }

        assertEquals("Sun, 06 Nov 1994 08:49:37 GMT", ifModifiedSince);
    }

    private class NotModifiedServlet extends HttpServlet {
        @Override
        protected void doGet(HttpServletRequest request, HttpServletResponse response) {
            ifModifiedSince = request.getHeader("If-Modified-Since");
            response.setStatus(HttpServletResponse.SC_NOT_MODIFIED);
        }
    }
}
