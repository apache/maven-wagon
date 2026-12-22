---
title: Introduction
author: 
  - Carlos Sanchez
date: 2006-03-07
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

# Maven Wagon SCM

**`wagon-scm` is deprecated since 3.6.0.** To publish a site to SCM, use the
[maven-scm-publish-plugin](/plugins/maven-scm-publish-plugin/).

This component is an implementation of Wagon provider for SCM (Source Control Management) systems, using [Maven SCM](/scm/).

It enables Maven to use remote repositories stored in SCM systems (Subversion, Git, ...) and to store Maven sites in SCMs.

# Maven SCM version

`wagon-scm` 3.6.0 uses Maven SCM 2. Declare SCM providers such as `maven-scm-provider-gitexe` in a 2.x version. A
`maven-scm-api` 1.x declared next to `wagon-scm` fails with `AbstractMethodError`, unless `maven-scm-manager-plexus` and
the provider are pinned to the same version.

# Features

- Deploy files and directories to several SCM using Maven SCM (only tested with Git and Subversion)
- Get files from several SCM using Maven SCM (only tested with Git and Subversion)
# Known issues

- If the file is changed by the SCM, the checksum calculation may not work
    - SVN: when a file has properties `svn:eol-style` or `svn:keywords` set
# See [maven-scm-publish-plugin](/plugins/maven-scm-publish-plugin/) to publish your site to SCM.
