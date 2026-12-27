---
title: Maven Wagon WebDAV
author: 
  - Carlos Sanchez
date: 2012-11-19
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

This Wagon provider is deprecated and will be removed in version 4.0.0. Its features will be partially folded into the default HTTP provider.

# Maven Wagon WebDAV

Use `wagon-webdav-jackrabbit` to publish a site or transfer files over WebDAV.
The artifact keeps its historical name and uses Apache HttpClient 4.5.

## Repository URLs

Use `davs://example.org/sites/project/` or `dav+https://example.org/sites/project/` for HTTPS.
The corresponding HTTP schemes are `dav` and `dav+http`. Wagon also accepts the older
`dav:https://` and `dav:http://` prefixes.

## Uploads and directory listings

Before uploading a file, Wagon uses `MKCOL` to create missing parent directories.
If a parent is missing, Wagon walks back up the path and creates the directories
from the top down. It stops on HTTP 401, 407 or 503.

`getFileList` uses `PROPFIND` to list the immediate children of a collection.
Directory names end in `/`. A literal `+` in a name stays a plus sign.

## System Properties

By default, a failed file transfer stops `putDirectory`. Set
`-Dwagon.webdav.continueOnFailure=true` before creating the provider to log a warning
and skip a file when `put(File, String)` throws `TransferFailedException`.
This setting also applies to individual file uploads. It does not suppress
`AuthorizationException` or `ResourceDoesNotExistException`.
