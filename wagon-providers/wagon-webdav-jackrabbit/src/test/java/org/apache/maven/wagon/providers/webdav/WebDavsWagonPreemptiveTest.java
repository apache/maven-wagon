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
package org.apache.maven.wagon.providers.webdav;

import javax.net.ssl.SSLContext;

import java.io.File;

import org.apache.maven.wagon.Wagon;
import org.apache.maven.wagon.shared.http.HttpConfiguration;
import org.apache.maven.wagon.shared.http.HttpMethodConfiguration;

/**
 * WebDAV Wagon Test
 *
 * @author <a href="mailto:joakim@erdfelt.com">Joakim Erdfelt</a>
 * @author <a href="mailto:carlos@apache.org">Carlos Sanchez</a>
 */
public class WebDavsWagonPreemptiveTest extends WebDavWagonTest {
    protected String getProtocol() {
        return "davs";
    }

    @Override
    protected SSLContext getServerSslContext() throws Exception {
        File keystore = getTestFile("src/test/resources/ssl/keystore");
        System.setProperty("javax.net.ssl.trustStore", keystore.getAbsolutePath());
        return createSslContext(keystore, "wagonhttp");
    }

    @Override
    protected Wagon getWagon() throws Exception {
        WebDavWagon wagon = (WebDavWagon) super.getWagon();
        wagon.setHttpConfiguration(
                new HttpConfiguration() //
                        .setAll(new HttpMethodConfiguration().setUsePreemptive(true)));
        return wagon;
    }

    @Override
    protected boolean supportPreemptiveAuthenticationPut() {
        return true;
    }

    @Override
    protected boolean supportPreemptiveAuthenticationGet() {
        return true;
    }
}
