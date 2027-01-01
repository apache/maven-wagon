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

import javax.inject.Named;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;

import org.apache.http.HttpEntity;
import org.apache.http.HttpException;
import org.apache.http.HttpStatus;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.util.EntityUtils;
import org.apache.maven.wagon.PathUtils;
import org.apache.maven.wagon.ResourceDoesNotExistException;
import org.apache.maven.wagon.TransferFailedException;
import org.apache.maven.wagon.WagonConstants;
import org.apache.maven.wagon.authorization.AuthorizationException;
import org.apache.maven.wagon.repository.Repository;
import org.apache.maven.wagon.shared.http.AbstractHttpClientWagon;

import static org.apache.maven.wagon.providers.webdav.DavMethods.DEPTH_0;
import static org.apache.maven.wagon.providers.webdav.DavMethods.DEPTH_1;
import static org.apache.maven.wagon.providers.webdav.DavMethods.PROPERTY_DISPLAYNAME;
import static org.apache.maven.wagon.providers.webdav.DavMethods.PROPERTY_RESOURCETYPE;
import static org.apache.maven.wagon.shared.http.HttpMessageUtils.formatResourceDoesNotExistMessage;

/**
 * <p>WebDavWagon</p>
 * <p/>
 * <p>Allows using a WebDAV remote repository for downloads and deployments</p>
 *
 * @author <a href="mailto:hisidro@exist.com">Henry Isidro</a>
 * @author <a href="mailto:joakime@apache.org">Joakim Erdfelt</a>
 * @author <a href="mailto:carlos@apache.org">Carlos Sanchez</a>
 * @author <a href="mailto:james@atlassian.com">James William Dumay</a>
 */
@Named("dav")
public class WebDavWagon extends AbstractHttpClientWagon {
    protected static final String CONTINUE_ON_FAILURE_PROPERTY = "wagon.webdav.continueOnFailure";

    private final boolean continueOnFailure = Boolean.getBoolean(CONTINUE_ON_FAILURE_PROPERTY);

    /**
     * Defines the protocol mapping to use.
     * <p/>
     * First string is the user definition way to define a WebDAV url,
     * the second string is the internal representation of that url.
     * <p/>
     * NOTE: The order of the mapping becomes the search order.
     */
    private static final String[][] PROTOCOL_MAP = new String[][] {
        {"dav:http://", "http://"}, /* maven 2.0.x url string format. (violates URI spec) */
        {"dav:https://", "https://"}, /* maven 2.0.x url string format. (violates URI spec) */
        {"dav+http://", "http://"}, /* URI spec compliant (protocol+transport) */
        {"dav+https://", "https://"}, /* URI spec compliant (protocol+transport) */
        {"dav://", "http://"}, /* URI spec compliant (protocol only) */
        {"davs://", "https://"} /* URI spec compliant (protocol only) */
    };

    /**
     * This wagon supports directory copying
     *
     * @return <code>true</code> always
     */
    public boolean supportsDirectoryCopy() {
        return true;
    }

    /**
     * Create directories in server as needed.
     * They are created one at a time until the whole path exists.
     *
     * @param dir path to be created in server from repository basedir
     * @throws IOException
     * @throws TransferFailedException
     */
    protected void mkdirs(String dir) throws IOException {
        Repository repository = getRepository();
        String basedir = repository.getBasedir();

        String baseUrl = repository.getProtocol() + "://" + repository.getHost();
        if (repository.getPort() != WagonConstants.UNKNOWN_PORT) {
            baseUrl += ":" + repository.getPort();
        }

        // create relative path that will always have a leading and trailing slash
        String relpath = normalize(getPath(basedir, dir));

        mkColPath(baseUrl, relpath);
    }

    /**
     * Resolves {@code .}, {@code ..} and empty segments, and returns the path with a leading and trailing slash.
     *
     * @throws java.util.NoSuchElementException if the path goes above its root
     */
    static String normalize(String path) {
        Deque<String> segments = new ArrayDeque<>();
        for (String segment : path.split("/")) {
            if ("..".equals(segment)) {
                segments.removeLast();
            } else if (!segment.isEmpty() && !".".equals(segment)) {
                segments.addLast(segment);
            }
        }
        return segments.isEmpty() ? "/" : "/" + String.join("/", segments) + "/";
    }

    /**
     * Creates every missing collection along {@code relpath}, one at a time.
     * <p>
     * {@code 201 Created} is a collection we made and {@code 405 Method Not Allowed} one that was already there. RFC 4918
     * section 9.3.1 asks for {@code 409 Conflict} when an ancestor is missing, but not every server follows it, so
     * other refusals also lead one step back. A login that is required or a server that is unavailable is no hint at a
     * missing ancestor and ends the walk. If no ancestor can be created or found, the first answer other than
     * {@code 409} is reported, because that is the refusal closest to the requested path.
     *
     * @param baseUrl scheme, host and port of the repository, without a trailing slash
     * @param relpath repository-relative path with a leading and trailing slash
     */
    void mkColPath(String baseUrl, String relpath) throws IOException {
        PathNavigator navigator = new PathNavigator(relpath);

        // step backwards until a collection exists or we create one
        int status;
        String refusal = null;
        do {
            String url = baseUrl + "/" + navigator.getPath();
            status = doMkCol(url);
            if (status == HttpStatus.SC_CREATED || status == HttpStatus.SC_METHOD_NOT_ALLOWED) {
                break;
            }
            if (refusal == null && status != HttpStatus.SC_CONFLICT) {
                refusal = unableToCreate(url, status);
            }
            if (status == HttpStatus.SC_UNAUTHORIZED
                    || status == HttpStatus.SC_PROXY_AUTHENTICATION_REQUIRED
                    || status == HttpStatus.SC_SERVICE_UNAVAILABLE) {
                // asking again at every level would repeat rejected credentials or the wait for the server
                break;
            }
        } while (navigator.backward());

        if (status != HttpStatus.SC_CREATED && status != HttpStatus.SC_METHOD_NOT_ALLOWED) {
            throw new IOException(
                    refusal != null ? refusal : unableToCreate(baseUrl + "/" + navigator.getPath(), status));
        }

        // traverse forward creating missing directories
        while (navigator.forward()) {
            String url = baseUrl + "/" + navigator.getPath();
            status = doMkCol(url);
            // a collection that already exists is as good as one we just created
            if (status != HttpStatus.SC_CREATED && status != HttpStatus.SC_METHOD_NOT_ALLOWED) {
                throw new IOException(unableToCreate(url, status));
            }
        }
    }

    private static String unableToCreate(String url, int status) {
        return "Unable to create collection: " + url + "; status code = " + status;
    }

    int doMkCol(String url) throws IOException {
        DavMethods.HttpMkcol method = new DavMethods.HttpMkcol(url);
        try (CloseableHttpResponse closeableHttpResponse = execute(method)) {
            return closeableHttpResponse.getStatusLine().getStatusCode();
        } catch (HttpException e) {
            throw new IOException(e.getMessage(), e);
        } finally {
            method.releaseConnection();
        }
    }

    /**
     * Copy a directory from local system to remote WebDAV server
     *
     * @param sourceDirectory      the local directory
     * @param destinationDirectory the remote destination
     * @throws TransferFailedException
     * @throws ResourceDoesNotExistException
     * @throws AuthorizationException
     */
    public void putDirectory(File sourceDirectory, String destinationDirectory)
            throws TransferFailedException, ResourceDoesNotExistException, AuthorizationException {
        for (File file : sourceDirectory.listFiles()) {
            if (file.isDirectory()) {
                putDirectory(file, destinationDirectory + "/" + file.getName());
            } else {
                String target = destinationDirectory + "/" + file.getName();

                put(file, target);
            }
        }
    }

    private boolean isDirectory(String url) throws IOException {
        CloseableHttpResponse closeableHttpResponse = null;
        DavMethods.HttpPropfind method = null;
        try {
            method = new DavMethods.HttpPropfind(url, PROPERTY_RESOURCETYPE, DEPTH_0);
            closeableHttpResponse = execute(method);

            List<MultiStatus.Response> responses = readMultiStatus(closeableHttpResponse);
            return responses != null && !responses.isEmpty() && responses.get(0).isCollection();
        } catch (HttpException e) {
            throw new IOException(e.getMessage(), e);
        } finally {
            // TODO olamy: not sure we still need this!!
            if (method != null) {
                method.releaseConnection();
            }
            if (closeableHttpResponse != null) {
                closeableHttpResponse.close();
            }
        }
    }

    public List<String> getFileList(String destinationDirectory)
            throws TransferFailedException, ResourceDoesNotExistException, AuthorizationException {
        String repositoryUrl = repository.getUrl();
        String url = repositoryUrl + (repositoryUrl.endsWith("/") ? "" : "/") + destinationDirectory;

        DavMethods.HttpPropfind method = null;
        CloseableHttpResponse closeableHttpResponse = null;
        try {
            if (isDirectory(url)) {
                method = new DavMethods.HttpPropfind(url, PROPERTY_DISPLAYNAME, DEPTH_1);
                closeableHttpResponse = execute(method);
                List<MultiStatus.Response> responses = readMultiStatus(closeableHttpResponse);
                if (responses != null) {
                    int requested = indexOfRequested(url, responses);
                    ArrayList<String> dirs = new ArrayList<>();
                    for (int i = 0; i < responses.size(); i++) {
                        if (i == requested) {
                            continue;
                        }

                        String entryUrl = decode(responses.get(i).getHref());
                        String fileName = PathUtils.filename(entryUrl);
                        if (entryUrl.endsWith("/")) {
                            // extract "dir/" part of "path.to.dir/"
                            fileName = PathUtils.filename(PathUtils.dirname(entryUrl)) + "/";
                        }

                        if (fileName != null && isPlainName(fileName)) {
                            dirs.add(fileName);
                        }
                    }
                    return dirs;
                }

                int statusCode = closeableHttpResponse.getStatusLine().getStatusCode();
                String reasonPhrase = closeableHttpResponse.getStatusLine().getReasonPhrase();
                if (statusCode == HttpStatus.SC_NOT_FOUND || statusCode == HttpStatus.SC_GONE) {
                    EntityUtils.consumeQuietly(closeableHttpResponse.getEntity());
                    throw new ResourceDoesNotExistException(
                            formatResourceDoesNotExistMessage(url, statusCode, reasonPhrase, getProxyInfo()));
                }
            }
        } catch (HttpException e) {
            throw new TransferFailedException(e.getMessage(), e);
        } catch (IOException e) {
            throw new TransferFailedException(e.getMessage(), e);
        } finally {
            // TODO olamy: not sure we still need this!!
            if (method != null) {
                method.releaseConnection();
            }
            if (closeableHttpResponse != null) {
                try {
                    closeableHttpResponse.close();
                } catch (IOException e) {
                    // ignore
                }
            }
        }
        // FIXME WAGON-580; actually the exception is wrong here; we need an IllegalStateException here
        throw new ResourceDoesNotExistException(
                "Destination path exists but is not a " + "WebDAV collection (directory): " + url);
    }

    /**
     * Whether a name from a listing of the server is a file or directory name, and not a path to somewhere else.
     */
    private static boolean isPlainName(String name) {
        String plain = name.endsWith("/") ? name.substring(0, name.length() - 1) : name;
        return !plain.isEmpty()
                && !plain.equals(".")
                && !plain.equals("..")
                && plain.indexOf('/') < 0
                && plain.indexOf('\\') < 0;
    }

    /**
     * Finds the requested collection among the responses, which list it together with its members in any order.
     *
     * @return the index, or {@code -1} if the collection is not listed
     */
    private static int indexOfRequested(String url, List<MultiStatus.Response> responses) throws IOException {
        String path = withoutTrailingSlash(URI.create(url).normalize().getPath());
        List<String> listed = new ArrayList<>();
        for (MultiStatus.Response response : responses) {
            String href = response.getHref().replaceFirst("^[A-Za-z][A-Za-z0-9+.-]*://[^/]*", "");
            listed.add(withoutTrailingSlash(decode(href)));
        }
        // an entry below another one is a member, even if it has the requested path
        if (listed.contains(path) && listed.stream().noneMatch(other -> path.startsWith(other + "/"))) {
            return listed.indexOf(path);
        }
        // A proxy can expose a different path. The collection is the shortest path and contains every member.
        if (listed.size() > 1) {
            String parent =
                    listed.stream().min(Comparator.comparingInt(String::length)).get();
            if (listed.stream().allMatch(entry -> entry.equals(parent) || entry.startsWith(parent + "/"))) {
                return listed.indexOf(parent);
            }
            return -1;
        }
        return !responses.isEmpty() && responses.get(0).getHref().endsWith("/") ? 0 : -1;
    }

    private static String withoutTrailingSlash(String path) {
        return path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
    }

    /**
     * Decodes a URI path, in which a plus sign is an ordinary character and not an encoded space.
     */
    private static String decode(String path) throws IOException {
        return URLDecoder.decode(path.replace("+", "%2B"), StandardCharsets.UTF_8.name());
    }

    /**
     * Reads the body of a PROPFIND response, which is only present when the server answered
     * {@code 207 Multi-Status}.
     *
     * @return the responses, or {@code null} if the status was not {@code 207} and the caller
     *     should inspect it itself
     * @throws IOException if the server answered {@code 207} without a body, or with one that
     *     cannot be parsed
     */
    private static List<MultiStatus.Response> readMultiStatus(CloseableHttpResponse response) throws IOException {
        if (response.getStatusLine().getStatusCode() != HttpStatus.SC_MULTI_STATUS) {
            return null;
        }
        HttpEntity entity = response.getEntity();
        if (entity == null) {
            // a transport fault rather than a missing resource, so it must not be reported as one
            throw new IOException("Multi-Status response has no body");
        }
        return MultiStatus.parse(entity.getContent()).getResponses();
    }

    public String getURL(Repository repository) {
        String url = repository.getUrl();

        // Process mappings first.
        for (String[] entry : PROTOCOL_MAP) {
            String protocol = entry[0];
            if (url.startsWith(protocol)) {
                return entry[1] + url.substring(protocol.length());
            }
        }

        // No mapping trigger? then just return as-is.
        return url;
    }

    public void put(File source, String resourceName)
            throws TransferFailedException, ResourceDoesNotExistException, AuthorizationException {
        try {
            super.put(source, resourceName);
        } catch (TransferFailedException e) {
            if (continueOnFailure) {
                // TODO use a logging mechanism here or a fireTransferWarning
                System.out.println("WARN: Skip unable to transfer '" + resourceName + "' from '" + source.getPath()
                        + "' due to " + e.getMessage());
            } else {
                throw e;
            }
        }
    }
}
