---
title: Introduction
author: 
  - Jason van Zyl
  - Hervé Boutemy
---

<!--
/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
-->

# Maven Wagon

Maven Wagon is a transport abstraction that is used in Maven's artifact and repository handling code.

Wagon defines a [unified API](./wagon-provider-api/), and it currently has the following providers:

- [File](./wagon-providers/wagon-file/)

- [HTTP](./wagon-providers/wagon-http/)

- [HTTP lightweight](./wagon-providers/wagon-http-lightweight/)

- [FTP](./wagon-providers/wagon-ftp/)

- [SSH/SCP](./wagon-providers/wagon-ssh/)

- [WebDAV](./wagon-providers/wagon-webdav-jackrabbit/)

- [SCM](./wagon-providers/wagon-scm/) (deprecated)

<img src="images/wagon-deps.png" width="529" height="398" border="0" usemap="#Wagon_dependencies" alt="Wagon Dependencies"/>
<map name="Wagon_dependencies" id="Wagon_dependencies">
          <area shape="rect" coords="94,0,221,32"     alt="wagon-provider-api" href="./wagon-provider-api/" />
          <area shape="rect" coords="330,0,459,32"    alt="wagon-provider-test" href="./wagon-provider-test/" />
          <area shape="rect" coords="329,37,425,70"   alt="wagon-tck-http" href="./wagon-tcks/wagon-tck-http/" />
          <area shape="rect" coords="159,68,226,100"  alt="wagon-file" href="./wagon-providers/wagon-file/" />
          <area shape="rect" coords="13,133,138,164"  alt="wagon-http-shared" href="./wagon-providers/wagon-http-shared/" />
          <area shape="rect" coords="159,110,304,141" alt="wagon-http-lightweight" href="./wagon-providers/wagon-http-lightweight/" />
          <area shape="rect" coords="159,151,226,183" alt="wagon-http" href="./wagon-providers/wagon-http/" />
          <area shape="rect" coords="159,193,257,225" alt="wagon-webdav-jackrabbit" href="./wagon-providers/wagon-webdav-jackrabbit/" />
          <area shape="rect" coords="159,234,226,266" alt="wagon-ftp" href="./wagon-providers/wagon-ftp/" />
          <area shape="rect" coords="12,298,134,330"  alt="wagon-ssh-common" href="./wagon-providers/wagon-ssh-common/" />
          <area shape="rect" coords="159,276,282,308" alt="wagon-ssh-external" href="./wagon-providers/wagon-ssh-external/" />
          <area shape="rect" coords="159,317,226,349" alt="wagon-ssh" href="./wagon-providers/wagon-ssh/" />
          <area shape="rect" coords="159,359,226,391" alt="wagon-scm" href="./wagon-providers/wagon-scm/" />
          <area shape="rect" coords="0,61,315,397"    alt="wagon-providers" href="./wagon-providers/" />
          <area shape="rect" coords="339,150,528,183" alt="HttpComponents" href="http://hc.apache.org/" />
          <area shape="rect" coords="340,193,455,225" alt="Jackrabbit" href="http://jackrabbit.apache.org/" />
          <area shape="rect" coords="340,234,480,266" alt="Commons Net" href="http://commons.apache.org/net/" />
          <area shape="rect" coords="340,318,405,350" alt="jsch" href="http://www.jcraft.com/jsch/" />
          <area shape="rect" coords="340,358,493,391" alt="maven-scm-api" href="/scm/maven-scm-api/" />
        </map> 

# Upgrade from 3.5.3 to 3.6.0

Wagon 3.6.0 requires Java 8. The following changes can affect an existing setup:

- **Dependencies.** No Wagon artifact depends on `plexus-utils` any more. A project which used it through
  `wagon-provider-api` needs to declare it. `wagon-ftp` needs `commons-io` through `commons-net` 3.13.0, so add it when
  you copy the provider's jars into Maven's `lib` directory.
- **Component descriptors.** The providers no longer ship `META-INF/plexus/components.xml`; they are indexed in
  `META-INF/sisu`. Maven is not affected. `plexus-container-default`, and a Sisu container with classpath scanning
  switched off, no longer find them.
- **Test support classes.** `WagonTestCase` and the classes built on it use JUnit 5 and no longer extend
  `PlexusTestCase`; `customizeContext()`, `runTest()`, `verifyMock()` and `testSkipped` are gone. The HTTP TCK reads its
  use cases from the resource named by `useCaseConfigsResource`. Tests of an external provider
  written against 3.5.3 need to be adapted.
- **FTPS** protects the data connection by default, see `dataChannelProtection` in the
  [FTP provider](./wagon-providers/wagon-ftp/).
- **SSH** uses the `com.github.mwiede:jsch` fork. It has the same packages as `com.jcraft:jsch`, so keep only one of
  them on a class path. Pageant needs JNA, which is no longer a dependency.
- **HTTP headers** configured for a repository are not sent to another origin on a redirect.
  `-Dmaven.wagon.http.originScopedHeaders=false` restores the previous behavior.
- **HTTP timeouts.** An `httpConfiguration` which sets no timeout no longer replaces the Wagon's timeouts with 60 seconds
  to connect and 30 minutes to read. Set `connectionTimeout` to choose a value.
- **Basic authentication.** A `basicAuth` realm of `ANY` matches any realm.
- **SSH authentication** tries a key named in `settings.xml`, then the SSH agent, then a default key file, which is
  `id_ed25519`, `id_ecdsa` or `id_rsa`, with `id_ed25519` last on a Java runtime without Ed25519. `id_dsa` is no longer
  looked for.
- **SCM** uses Maven SCM 2. Do not keep `maven-scm-api` 1.x next to `wagon-scm`, see the
  [SCM provider](./wagon-providers/wagon-scm/).

# Deprecation Notice

`wagon-scm` is deprecated since 3.6.0. To publish a site to SCM, use the
[maven-scm-publish-plugin](/plugins/maven-scm-publish-plugin/).

The following Wagon providers are deprecated and will be removed in version 4.0.0:

- [HTTP lightweight](./wagon-providers/wagon-http-lightweight/)

- [FTP](./wagon-providers/wagon-ftp/)

- [SSH/SCP](./wagon-providers/wagon-ssh/)

- [WebDAV](./wagon-providers/wagon-webdav-jackrabbit/)

