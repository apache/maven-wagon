---
title: Maven Wagon FTP
author: 
  - Carlos Sanchez
date: 2006-06-04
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

# Maven Wagon FTP

This component is an implementation of Wagon provider for FTP and FTPS access. It uses [Apache Commons Net](https://commons.apache.org/proper/commons-net/) as lower level layer.

It enables Maven to use remote repositories stored in FTP servers and to deploy sites to them.

# Features

- Get files from FTP Server
- Deploy files and directories to FTP server

# Configuration

- `passiveMode` default: **true**
- `controlEncoding` default: **"ISO-8859-1"**, set from `org.apache.commons.net.ftp.FTP.DEFAULT_CONTROL_ENCODING`
- `securityProtocol` default: **TLS**, FTPS security protocol, TLS or SSL
- `implicit` default: **false**
- `endpointChecking` default: **true**
- `dataChannelProtection` default: **P**, FTPS only. `C` sends file content and listings unencrypted, an empty value
  sends no `PROT` command

A server which requires the data connection to reuse the TLS session of the control connection, the default of vsftpd
and ProFTPD, rejects the protected data connection of this provider. Relax that requirement on the server, or set
`dataChannelProtection` to `C` if the server accepts it.

The certificate of an FTPS server has to be issued by an authority in the trust store of the JVM. For a self-signed
certificate, import it into a copy of the JVM's `cacerts` file, because the copy replaces the original for every
connection, and add `-Djavax.net.ssl.trustStore=/path/to/copy -Djavax.net.ssl.trustStorePassword=changeit` to
`MAVEN_OPTS`. `changeit` is the default password of `cacerts`.

# Sample Configuration

## pom.xml

```
<project>
    ...
    <distributionManagement>
        ...
        <site>
            <id>ftp.server.id</id>
            <!--<url>ftp://ftp.example.com</url>-->
            <url>ftps://secure.example.com</url>
        </site>
    </distributionManagement>
    ...
    <build>
        <extensions>
            <extension>
                <groupId>org.apache.maven.wagon</groupId>
                <artifactId>wagon-ftp</artifactId>
            </extension>
        </extensions>
        ...
    </build>
    ...
</project>
```

## settings.xml

```
<settings>
    ...
    <servers>
        ...
        <server>
            <id>ftp.server.id</id>
            <username>username</username>
            <password>password</password>
            <configuration>
                <endpointChecking>false</endpointChecking>
            </configuration>
        </server>
    </servers>
</settings>
```
