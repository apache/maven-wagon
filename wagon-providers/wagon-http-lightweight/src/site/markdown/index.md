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

# Known Limitation

An upload is held in memory until it is complete, so a file that does not fit into the Java heap cannot be uploaded.
Downloads are streamed.
