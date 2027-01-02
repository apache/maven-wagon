---
title: Maven Wagon HTTP lightweight
author: 
  - Carlos Sanchez
date: 2011-09-20
---

<!--
Licensed to the Apache Software Foundation (ASF) under one
or more contributor license agreements.  See the NOTICE file
distributed with this work for additional information
regarding copyright ownership.  The ASF licenses this file
to you under the Apache License, Version 2.0 (the
"License"); you may not use this file except in compliance
with the License.  You may obtain a copy of the License at

http://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing,
software distributed under the License is distributed on an
"AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
KIND, either express or implied.  See the License for the
specific language governing permissions and limitations
under the License.
-->

# Deprecation Notice

This Wagon provider is deprecated and will be removed in version 4.0.0.

# Maven Wagon HTTP lightweight

This provider uses the JDK's `HttpURLConnection` to download and upload files over HTTP and HTTPS.

## Use outside Maven

Add `org.apache.maven.wagon:wagon-http-lightweight` to your project. You can construct
the provider directly without a container or a call to `setAuthenticator`.
The following method downloads a file relative to the repository URL.

```java
import java.nio.file.Path;
import org.apache.maven.wagon.providers.http.LightweightHttpWagon;
import org.apache.maven.wagon.repository.Repository;

class Download {
    static void download(String baseUrl, String resource, Path destination) throws Exception {
        LightweightHttpWagon wagon = new LightweightHttpWagon();
        wagon.connect(new Repository("repository", baseUrl));
        try {
            wagon.get(resource, destination.toFile());
        } finally {
            wagon.disconnect();
        }
    }
}
```

# Configuration

Set these elements in the `<configuration>` of the matching `<server>` in `settings.xml`:

| Element | Default | Meaning |
| --- | --- | --- |
| `httpHeaders` | none | headers for every request to the repository |
| `preemptiveAuthentication` | `false` | send the credentials with the first request; `-Dmaven.wagon.http.preemptiveAuthentication=true` does this for all repositories |
| `useCache` | `false` | allow a cached response; otherwise a download sends `Pragma: no-cache` |

# Redirects

Downloads and `resourceExists` follow redirects. The system properties are the same as for the
[HTTP provider](../wagon-http/):

- A redirect from `https` to `http` fails, unless `maven.wagon.http.allowInsecureRedirects` is `true`.
- Configured headers other than `User-Agent` are sent only to the origin of the repository, unless
  `maven.wagon.http.originScopedHeaders` is `false`.
- The credentials are used only for the origin of the repository. If an `http` repository on port 80 redirects to
  `https` on port 443 of the same host, they are used there too when the server asks for them.

# Known Limitation

An upload is held in memory until it is complete, so a file that does not fit into the Java heap cannot be uploaded.
Downloads are streamed.
