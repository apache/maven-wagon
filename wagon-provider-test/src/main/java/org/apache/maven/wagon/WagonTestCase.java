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
package org.apache.maven.wagon;

import javax.inject.Inject;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.NoSuchAlgorithmException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.apache.maven.wagon.authentication.AuthenticationException;
import org.apache.maven.wagon.authentication.AuthenticationInfo;
import org.apache.maven.wagon.authorization.AuthorizationException;
import org.apache.maven.wagon.events.TransferEvent;
import org.apache.maven.wagon.events.TransferListener;
import org.apache.maven.wagon.observers.ChecksumObserver;
import org.apache.maven.wagon.observers.Debug;
import org.apache.maven.wagon.repository.Repository;
import org.apache.maven.wagon.repository.RepositoryPermissions;
import org.apache.maven.wagon.resource.Resource;
import org.codehaus.plexus.ContainerConfiguration;
import org.codehaus.plexus.PlexusConstants;
import org.codehaus.plexus.PlexusContainer;
import org.codehaus.plexus.testing.PlexusExtension;
import org.codehaus.plexus.testing.PlexusTest;
import org.codehaus.plexus.testing.PlexusTestConfiguration;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;
import org.mockito.invocation.InvocationOnMock;
import org.mockito.stubbing.Answer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

/**
 * @author <a href="mailto:jason@maven.org">Jason van Zyl</a>
 */
@PlexusTest
public abstract class WagonTestCase extends LegacyTestResources implements PlexusTestConfiguration {
    @Override
    public void customizeConfiguration(ContainerConfiguration configuration) {
        // the providers are @Named beans now, so the container has to read META-INF/sisu
        configuration.setClassPathScanning(PlexusConstants.SCANNING_INDEX);
    }

    protected static Logger logger = LoggerFactory.getLogger(WagonTestCase.class);

    static final class ProgressAnswer implements Answer<Object> {
        private int size;

        public Object answer(InvocationOnMock invocation) {
            int length = invocation.getArgument(2);
            size += length;
            return null;
        }

        public int getSize() {
            return size;
        }
    }

    protected static final String TEST_CONTENT = "test-resource.txt\n";

    protected static final String TEST_CKSUM = cksum(TEST_CONTENT);

    protected static final String POM = "pom.xml";

    protected Repository localRepository;

    protected Repository testRepository;

    protected String localRepositoryPath;

    protected File sourceFile;

    protected File destFile;

    protected String resource;

    /** @deprecated Use Jupiter assumptions to skip a test. */
    @Deprecated
    protected boolean testSkipped;

    protected File artifactSourceFile;

    protected File artifactDestFile;

    protected ChecksumObserver checksumObserver;

    protected TransferListener mockTransferListener;

    // ----------------------------------------------------------------------
    // Constructors
    // ----------------------------------------------------------------------

    /** The hint is only known at run time, so this needs the container rather than @Named. */
    @Inject
    private PlexusContainer container;

    private String testName;

    /** Replaces TestCase.getName(), which the subclasses use to build unique file names. */
    public String getName() {
        return testName;
    }

    /** Was inherited from PlexusTestCase; plexus-testing keeps it on PlexusExtension. */
    public static File getTestFile(String path) {
        return PlexusExtension.getTestFile(path);
    }

    /** Was inherited from PlexusTestCase; plexus-testing keeps it on PlexusExtension. */
    public static String getTestPath(String path) {
        return PlexusExtension.getTestPath(path);
    }

    /** Was inherited from PlexusTestCase; plexus-testing keeps it on PlexusExtension. */
    public static String getBasedir() {
        return PlexusExtension.getBasedir();
    }

    /** @deprecated Jupiter supplies the name through {@link TestInfo}. */
    @Deprecated
    public void setName(String name) {
        testName = name;
    }

    /** @deprecated Use {@link PlexusExtension#getTestFile(String, String)}. */
    @Deprecated
    public static File getTestFile(String basedir, String path) {
        return PlexusExtension.getTestFile(basedir, path);
    }

    /** @deprecated Use {@link PlexusExtension#getTestPath(String, String)}. */
    @Deprecated
    public static String getTestPath(String basedir, String path) {
        return PlexusExtension.getTestPath(basedir, path);
    }

    /** @deprecated Inject the container or the required component directly. */
    @Deprecated
    protected PlexusContainer getContainer() {
        return container;
    }

    /** @deprecated Inject the required component directly. */
    @Deprecated
    protected <T> T lookup(Class<T> role) throws Exception {
        return getContainer().lookup(role);
    }

    /** @deprecated Inject the required component directly. */
    @Deprecated
    protected <T> T lookup(Class<T> role, String hint) throws Exception {
        return getContainer().lookup(role, hint);
    }

    /** @deprecated Use a typed lookup on the injected container. */
    @Deprecated
    @SuppressWarnings("unchecked")
    protected <T> T lookup(String role) throws Exception {
        return (T) getContainer().lookup(role);
    }

    /** @deprecated Use a typed lookup on the injected container. */
    @Deprecated
    @SuppressWarnings("unchecked")
    protected <T> T lookup(String role, String hint) throws Exception {
        return (T) getContainer().lookup(role, hint);
    }

    /** @deprecated Release the component through the injected container. */
    @Deprecated
    protected void release(Object component) throws Exception {
        getContainer().release(component);
    }

    /** @deprecated Configure the injected container directly. */
    @Deprecated
    protected void customizeContext() throws Exception {
        getContainer().getContext().put("test.repository", localRepositoryPath);
    }

    /**
     * Invokes a named test for callers of the old JUnit 3 hook. Jupiter runs its own tests directly.
     * @deprecated Use Jupiter's test lifecycle.
     */
    @Deprecated
    protected void runTest() throws Throwable {
        if (!testSkipped) {
            try {
                getClass().getMethod(getName()).invoke(this);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        }
    }

    /**
     * Kept as its own callback rather than a parameter on setUp: eight subclasses override setUp()
     * and call super.setUp(), and widening that signature would break every one of them. A
     * superclass @BeforeEach runs before the subclass's, so the name is set in time.
     */
    @BeforeEach
    final void captureTestName(TestInfo testInfo) {
        testName = testInfo.getTestMethod().map(Method::getName).orElseGet(testInfo::getDisplayName);
    }

    @BeforeEach
    public void setUp() throws Exception {
        checksumObserver = new ChecksumObserver();

        mockTransferListener = mock(TransferListener.class);
    }

    // ----------------------------------------------------------------------
    // Methods that should be provided by subclasses for proper testing
    // ----------------------------------------------------------------------

    /**
     * URL of the repository. For a complete test it should point to a non existing folder so we also check for the
     * creation of new folders in the remote site. <p/> return the URL of the repository as specified by Wagon syntax
     */
    protected abstract String getTestRepositoryUrl() throws IOException;

    /**
     * Protocol id of the Wagon to use, eg. <code>scp</code>, <code>ftp</code>
     *
     * @return the protocol id
     */
    protected abstract String getProtocol();

    // ----------------------------------------------------------------------
    // 1. Create a local file repository which mimic a users local file
    // Repository.
    //
    // 2. Create a test repository for the type of wagon we are testing. So,
    // for example, for testing the file wagon we might have a test
    // repository url of file://${basedir}/target/file-repository.
    // ----------------------------------------------------------------------

    protected void setupRepositories() throws Exception {
        resource = "test-resource";

        // ----------------------------------------------------------------------
        // Create the test repository for the wagon we are testing.
        // ----------------------------------------------------------------------

        testRepository = new Repository();

        testRepository.setUrl(getTestRepositoryUrl());

        testRepository.setPermissions(getPermissions());

        // ----------------------------------------------------------------------
        // Create a test local repository.
        // ----------------------------------------------------------------------

        File file = FileTestUtils.createDir("local-repository");
        localRepositoryPath = file.getPath();

        localRepository = createFileRepository(file.toPath().toUri().toASCIIString());

        message("Local repository: " + localRepository);

        File f = new File(localRepositoryPath);

        if (!f.exists()) {
            f.mkdirs();
        }
    }

    protected void setupWagonTestingFixtures() throws Exception {}

    protected void tearDownWagonTestingFixtures() throws Exception {}

    // ----------------------------------------------------------------------
    //
    // ----------------------------------------------------------------------

    protected AuthenticationInfo getAuthInfo() {
        return new AuthenticationInfo();
    }

    protected RepositoryPermissions getPermissions() {
        return new RepositoryPermissions();
    }

    protected Wagon getWagon() throws Exception {
        Wagon wagon = container.lookup(Wagon.class, getProtocol());

        Debug debug = new Debug();

        wagon.addSessionListener(debug);

        wagon.addTransferListener(debug);

        return wagon;
    }

    /**
     * @param cmd the executable to run, not null.
     * @return <code>true</code>
     */
    public static boolean isSystemCmd(String cmd) {
        try {
            Runtime.getRuntime().exec(cmd);

            return true;
        } catch (IOException e) {
            return false;
        }
    }

    protected void message(String message) {
        logger.info(message);
    }

    // ----------------------------------------------------------------------
    //
    // ----------------------------------------------------------------------

    @Test
    public void testWagon() throws Exception {
        setupWagonTestingFixtures();

        setupRepositories();

        fileRoundTripTesting();

        tearDownWagonTestingFixtures();
    }

    /**
     * A wagon keeps its connection and listeners, so every lookup must return a new one. Plexus declared this as
     * {@code per-lookup}; with JSR-330 it holds only as long as the wagon is not annotated {@code @Singleton}.
     */
    @Test
    public void testWagonLookupReturnsNewInstance() throws Exception {
        assertNotSame(container.lookup(Wagon.class, getProtocol()), container.lookup(Wagon.class, getProtocol()));
    }

    @Test
    public void testWagonGetIfNewerIsNewer() throws Exception {
        if (supportsGetIfNewer()) {
            setupWagonTestingFixtures();
            setupRepositories();
            int expectedSize = putFile();
            getIfNewer(
                    getExpectedLastModifiedOnGet(testRepository, new Resource(resource)) + 30000, false, expectedSize);
        }
    }

    protected boolean supportsGetIfNewer() {
        return true;
    }

    @Test
    public void testWagonGetIfNewerIsSame() throws Exception {
        if (supportsGetIfNewer()) {
            setupWagonTestingFixtures();
            setupRepositories();
            int expectedSize = putFile();
            getIfNewer(getExpectedLastModifiedOnGet(testRepository, new Resource(resource)), false, expectedSize);
        }
    }

    @Test
    public void testWagonGetIfNewerIsOlder() throws Exception {
        if (supportsGetIfNewer()) {
            setupWagonTestingFixtures();
            setupRepositories();
            int expectedSize = putFile();
            getIfNewer(new SimpleDateFormat("yyyy-MM-dd").parse("2006-01-01").getTime(), true, expectedSize);
        }
    }

    private void getIfNewer(long timestamp, boolean expectedResult, int expectedSize) throws Exception {
        Wagon wagon = getWagon();

        ProgressAnswer progressAnswer = setupGetIfNewerTest(wagon, expectedResult, expectedSize);

        connectWagon(wagon);

        boolean result = wagon.getIfNewer(this.resource, destFile, timestamp);
        assertEquals(expectedResult, result);

        disconnectWagon(wagon);

        assertGetIfNewerTest(progressAnswer, expectedResult, expectedSize);

        tearDownWagonTestingFixtures();
    }

    protected ProgressAnswer setupGetIfNewerTest(Wagon wagon, boolean expectedResult, int expectedSize)
            throws NoSuchAlgorithmException, IOException {
        checksumObserver = new ChecksumObserver();

        destFile = FileTestUtils.createUniqueFile(getName(), getName());
        destFile.delete();
        assertFalse(destFile.exists());
        destFile.deleteOnExit();

        ProgressAnswer progressAnswer = null;
        if (expectedResult) {
            progressAnswer = replaceMockForGet(wagon, expectedSize);
        } else {
            replaceMockForSkippedGetIfNewer(wagon, expectedSize);
        }
        return progressAnswer;
    }

    protected void assertGetIfNewerTest(ProgressAnswer progressAnswer, boolean expectedResult, int expectedSize)
            throws IOException {
        if (expectedResult) {
            verifyMock(progressAnswer, expectedSize);

            assertNotNull(checksumObserver.getActualChecksum(), "check checksum is not null");

            assertEquals(TEST_CKSUM, checksumObserver.getActualChecksum(), "compare checksums");

            // Now compare the contents of the artifact that was placed in
            // the repository with the contents of the artifact that was
            // retrieved from the repository.

            byte[] sourceContent = Files.readAllBytes(sourceFile.toPath());
            byte[] destContent = Files.readAllBytes(destFile.toPath());
            assertArrayEquals(sourceContent, destContent);
        } else {
            assertNull(checksumObserver.getActualChecksum(), "check checksum is null");

            assertFalse(destFile.exists());
        }
    }

    private void replaceMockForSkippedGetIfNewer(Wagon wagon, int expectedSize) {
        Resource resource = new Resource(this.resource);
        mockTransferListener.transferInitiated(createTransferEvent(
                wagon, resource, TransferEvent.TRANSFER_INITIATED, TransferEvent.REQUEST_GET, destFile));
        resource = new Resource(this.resource);
        resource.setContentLength(getExpectedContentLengthOnGet(expectedSize));
        resource.setLastModified(getExpectedLastModifiedOnGet(testRepository, resource));
        // TODO: transfer skipped event?
        // mockTransferListener.transferSkipped( createTransferEvent( wagon, resource, TransferEvent.TRANSFER_STARTED,
        // TransferEvent.REQUEST_GET, destFile ) );
    }

    @Test
    public void testWagonPutDirectory() throws Exception {
        setupWagonTestingFixtures();

        setupRepositories();

        Wagon wagon = getWagon();

        if (wagon.supportsDirectoryCopy()) {
            sourceFile = new File(FileTestUtils.getTestOutputDir(), "directory-copy");

            FileTestUtils.deleteDirectory(sourceFile.toPath());

            writeTestFile("test-resource-1.txt");
            writeTestFile("a/test-resource-2.txt");
            writeTestFile("a/b/test-resource-3.txt");
            writeTestFile("c/test-resource-4.txt");
            writeTestFile("d/e/f/test-resource-5.txt");

            wagon.connect(testRepository, getAuthInfo());

            wagon.putDirectory(sourceFile, "directory-copy");

            destFile = FileTestUtils.createUniqueFile(getName(), getName());

            destFile.deleteOnExit();

            wagon.get("directory-copy/test-resource-1.txt", destFile);
            wagon.get("directory-copy/a/test-resource-2.txt", destFile);
            wagon.get("directory-copy/a/b/test-resource-3.txt", destFile);
            wagon.get("directory-copy/c/test-resource-4.txt", destFile);
            wagon.get("directory-copy/d/e/f/test-resource-5.txt", destFile);

            wagon.disconnect();
        }

        tearDownWagonTestingFixtures();
    }

    /**
     * Test for putting a directory with a destination that multiple directories deep, all of which haven't been
     * created.
     *
     * @throws Exception
     * @since 1.0-beta-2
     */
    @Test
    public void testWagonPutDirectoryDeepDestination() throws Exception {
        setupWagonTestingFixtures();

        setupRepositories();

        Wagon wagon = getWagon();

        if (wagon.supportsDirectoryCopy()) {
            sourceFile = new File(FileTestUtils.getTestOutputDir(), "deep0/deep1/deep2");

            FileTestUtils.deleteDirectory(sourceFile.toPath());

            writeTestFile("test-resource-1.txt");
            writeTestFile("a/test-resource-2.txt");
            writeTestFile("a/b/test-resource-3.txt");
            writeTestFile("c/test-resource-4.txt");
            writeTestFile("d/e/f/test-resource-5.txt");

            wagon.connect(testRepository, getAuthInfo());

            wagon.putDirectory(sourceFile, "deep0/deep1/deep2");

            destFile = FileTestUtils.createUniqueFile(getName(), getName());

            destFile.deleteOnExit();

            wagon.get("deep0/deep1/deep2/test-resource-1.txt", destFile);
            wagon.get("deep0/deep1/deep2/a/test-resource-2.txt", destFile);
            wagon.get("deep0/deep1/deep2/a/b/test-resource-3.txt", destFile);
            wagon.get("deep0/deep1/deep2/c/test-resource-4.txt", destFile);
            wagon.get("deep0/deep1/deep2/d/e/f/test-resource-5.txt", destFile);

            wagon.disconnect();
        }

        tearDownWagonTestingFixtures();
    }

    /**
     * Test that when putting a directory that already exists new files get also copied
     *
     * @throws Exception
     * @since 1.0-beta-1
     */
    @Test
    public void testWagonPutDirectoryWhenDirectoryAlreadyExists() throws Exception {

        final String dirName = "directory-copy-existing";

        final String resourceToCreate = "test-resource-1.txt";

        final String[] resources = {"a/test-resource-2.txt", "a/b/test-resource-3.txt", "c/test-resource-4.txt"};

        setupWagonTestingFixtures();

        setupRepositories();

        Wagon wagon = getWagon();

        if (wagon.supportsDirectoryCopy()) {
            sourceFile = new File(FileTestUtils.getTestOutputDir(), dirName);

            FileTestUtils.deleteDirectory(sourceFile.toPath());

            createDirectory(wagon, resourceToCreate, dirName);

            for (String resource : resources) {
                writeTestFile(resource);
            }

            wagon.connect(testRepository, getAuthInfo());

            wagon.putDirectory(sourceFile, dirName);

            List<String> resourceNames = new ArrayList<>(resources.length + 1);

            resourceNames.add(dirName + "/" + resourceToCreate);
            for (String resource : resources) {
                resourceNames.add(dirName + "/" + resource);
            }

            assertResourcesAreInRemoteSide(wagon, resourceNames);

            wagon.disconnect();
        }

        tearDownWagonTestingFixtures();
    }

    /**
     * Test that when putting a directory that already exists new files get also copied and destination is "."
     *
     * @throws Exception
     * @since 1.0-beta-1
     */
    @Test
    public void testWagonPutDirectoryForDot() throws Exception {
        final String resourceToCreate = "test-resource-1.txt";

        final String[] resources = {"a/test-resource-2.txt", "a/b/test-resource-3.txt", "c/test-resource-4.txt"};

        setupWagonTestingFixtures();

        setupRepositories();

        Wagon wagon = getWagon();

        if (wagon.supportsDirectoryCopy()) {
            sourceFile = new File(FileTestUtils.getTestOutputDir(), "dot-repo");

            FileTestUtils.deleteDirectory(sourceFile.toPath());

            createDirectory(wagon, resourceToCreate, ".");

            for (String resource : resources) {
                writeTestFile(resource);
            }

            wagon.connect(testRepository, getAuthInfo());

            wagon.putDirectory(sourceFile, ".");

            List<String> resourceNames = new ArrayList<>(resources.length + 1);

            resourceNames.add(resourceToCreate);
            Collections.addAll(resourceNames, resources);

            assertResourcesAreInRemoteSide(wagon, resourceNames);

            wagon.disconnect();
        }

        tearDownWagonTestingFixtures();
    }

    /**
     * Create a directory with a resource and check that the other ones don't exist
     *
     * @param wagon
     * @param resourceToCreate name of the resource to be created
     * @param dirName          directory name to create
     * @throws Exception
     */
    protected void createDirectory(Wagon wagon, String resourceToCreate, String dirName) throws Exception {
        writeTestFile(resourceToCreate);
    }

    protected void assertResourcesAreInRemoteSide(Wagon wagon, List<String> resourceNames)
            throws IOException, TransferFailedException, ResourceDoesNotExistException, AuthorizationException {
        for (String resourceName : resourceNames) {
            File destFile = FileTestUtils.createUniqueFile(getName(), resourceName);

            destFile.deleteOnExit();

            wagon.get(resourceName, destFile);
        }
    }

    /**
     * Assert that a resource does not exist in the remote wagon system
     *
     * @param wagon        wagon to get the resource from
     * @param resourceName name of the resource
     * @throws IOException             if a temp file can't be created
     * @throws AuthorizationException
     * @throws TransferFailedException
     * @since 1.0-beta-1
     */
    protected void assertNotExists(Wagon wagon, String resourceName)
            throws IOException, TransferFailedException, AuthorizationException {
        File tmpFile = File.createTempFile("wagon", null);
        try {
            wagon.get(resourceName, tmpFile);
            fail("Resource exists: " + resourceName);
        } catch (ResourceDoesNotExistException e) {
            // ok
        } finally {
            tmpFile.delete();
        }
    }

    private void writeTestFile(String child) throws IOException {
        File dir = new File(sourceFile, child);
        dir.getParentFile().mkdirs();
        Files.write(dir.toPath().toAbsolutePath(), child.getBytes());
    }

    @Test
    public void testFailedGet() throws Exception {
        setupWagonTestingFixtures();

        setupRepositories();

        message("Getting test artifact from test repository " + testRepository);

        Wagon wagon = getWagon();

        wagon.addTransferListener(checksumObserver);

        wagon.connect(testRepository, getAuthInfo());

        destFile = FileTestUtils.createUniqueFile(getName(), getName());

        destFile.deleteOnExit();

        try {
            wagon.get("fubar.txt", destFile);
            fail("File was found when it shouldn't have been");
        } catch (ResourceDoesNotExistException e) {
            // expected
            assertTrue(true);
        } finally {
            wagon.removeTransferListener(checksumObserver);

            wagon.disconnect();

            tearDownWagonTestingFixtures();
        }
    }

    @Test
    public void testFailedGetIfNewer() throws Exception {
        if (supportsGetIfNewer()) {
            setupWagonTestingFixtures();
            setupRepositories();
            message("Getting test artifact from test repository " + testRepository);
            Wagon wagon = getWagon();
            wagon.addTransferListener(checksumObserver);
            wagon.connect(testRepository, getAuthInfo());
            destFile = FileTestUtils.createUniqueFile(getName(), getName());
            destFile.deleteOnExit();
            try {
                wagon.getIfNewer("fubar.txt", destFile, 0);
                fail("File was found when it shouldn't have been");
            } catch (ResourceDoesNotExistException e) {
                // expected
                assertTrue(true);
            } finally {
                wagon.removeTransferListener(checksumObserver);

                wagon.disconnect();

                tearDownWagonTestingFixtures();
            }
        }
    }

    /**
     * Test {@link Wagon#getFileList(String)}.
     *
     * @throws Exception
     * @since 1.0-beta-2
     */
    @Test
    public void testWagonGetFileList() throws Exception {
        setupWagonTestingFixtures();

        setupRepositories();

        String dirName = "file-list";

        String filenames[] = new String[] {
            "test-resource.txt", "test-resource.pom", "test-resource b.txt", "more-resources.dat", ".index.txt"
        };

        for (String filename : filenames) {
            putFile(dirName + "/" + filename, dirName + "/" + filename, filename + "\n");
        }

        Wagon wagon = getWagon();

        wagon.connect(testRepository, getAuthInfo());

        try {
            List<String> list = wagon.getFileList(dirName);
            assertNotNull(list, "file list should not be null.");
            assertTrue(
                    list.size() >= filenames.length,
                    "file list should contain more items (actually contains '" + list + "').");

            for (String filename : filenames) {
                assertTrue(list.contains(filename), "Filename '" + filename + "' should be in list.");
            }

            // WAGON-250
            list = wagon.getFileList("");
            assertNotNull(list, "file list should not be null.");
            assertFalse(list.isEmpty(), "file list should contain items (actually contains '" + list + "').");
            assertTrue(list.contains("file-list/"));
            assertFalse(list.contains("file-list"));
            assertFalse(list.contains("."));
            assertFalse(list.contains(".."));
            assertFalse(list.contains("./"));
            assertFalse(list.contains("../"));
        } catch (UnsupportedOperationException e) {
            // Some providers don't support this
            Assumptions.assumeFalse(false);
        } finally {
            wagon.disconnect();

            tearDownWagonTestingFixtures();
        }
    }

    /**
     * Test {@link Wagon#getFileList(String)} when the directory does not exist.
     *
     * @throws Exception
     * @since 1.0-beta-2
     */
    @Test
    public void testWagonGetFileListWhenDirectoryDoesNotExist() throws Exception {
        setupWagonTestingFixtures();

        setupRepositories();

        String dirName = "file-list-unexisting";

        Wagon wagon = getWagon();

        wagon.connect(testRepository, getAuthInfo());

        try {
            wagon.getFileList(dirName);
            fail("getFileList on unexisting directory must throw ResourceDoesNotExistException");
        } catch (ResourceDoesNotExistException e) {
            // expected
        } catch (UnsupportedOperationException e) {
            // Some providers don't support this
            Assumptions.assumeFalse(false);
        } finally {
            wagon.disconnect();

            tearDownWagonTestingFixtures();
        }
    }

    /**
     * Test for an existing resource.
     *
     * @throws Exception
     * @since 1.0-beta-2
     */
    @Test
    public void testWagonResourceExists() throws Exception {
        setupWagonTestingFixtures();

        setupRepositories();

        Wagon wagon = getWagon();

        putFile();

        wagon.connect(testRepository, getAuthInfo());

        assertTrue(wagon.resourceExists(sourceFile.getName()), sourceFile.getName() + " does not exist");

        wagon.disconnect();

        tearDownWagonTestingFixtures();
    }

    /**
     * Test for an invalid resource.
     *
     * @throws Exception
     * @since 1.0-beta-2
     */
    @Test
    public void testWagonResourceNotExists() throws Exception {
        setupWagonTestingFixtures();

        setupRepositories();

        Wagon wagon = getWagon();

        wagon.connect(testRepository, getAuthInfo());

        assertFalse(wagon.resourceExists("a/bad/resource/name/that/should/not/exist.txt"));

        wagon.disconnect();

        tearDownWagonTestingFixtures();
    }

    // ----------------------------------------------------------------------
    // File <--> File round trip testing
    // ----------------------------------------------------------------------
    // We are testing taking a file, our sourcefile, and placing it into the
    // test repository that we have setup.
    // ----------------------------------------------------------------------

    protected void putFile(String resourceName, String testFileName, String content) throws Exception {
        sourceFile = new File(FileTestUtils.getTestOutputDir(), testFileName);
        sourceFile.getParentFile().mkdirs();
        Files.write(sourceFile.toPath().toAbsolutePath(), content.getBytes());

        Wagon wagon = getWagon();

        ProgressAnswer progressAnswer = replayMockForPut(resourceName, content, wagon);

        message("Putting test artifact: " + resourceName + " into test repository " + testRepository);

        connectWagon(wagon);

        wagon.put(sourceFile, resourceName);

        disconnectWagon(wagon);

        verifyMock(progressAnswer, content.length());
    }

    protected ProgressAnswer replayMockForPut(String resourceName, String content, Wagon wagon) {
        Resource resource = new Resource(resourceName);
        mockTransferListener.transferInitiated(createTransferEvent(
                wagon, resource, TransferEvent.TRANSFER_INITIATED, TransferEvent.REQUEST_PUT, sourceFile));
        resource = new Resource(resourceName);
        resource.setContentLength(content.length());
        resource.setLastModified(sourceFile.lastModified());
        mockTransferListener.transferStarted(createTransferEvent(
                wagon, resource, TransferEvent.TRANSFER_STARTED, TransferEvent.REQUEST_PUT, sourceFile));
        ProgressAnswer progressAnswer = new ProgressAnswer();
        doAnswer(progressAnswer)
                .when(mockTransferListener)
                .transferProgress(
                        eq(createTransferEvent(
                                wagon,
                                resource,
                                TransferEvent.TRANSFER_PROGRESS,
                                TransferEvent.REQUEST_PUT,
                                sourceFile)),
                        any(byte[].class),
                        anyInt());

        mockTransferListener.transferCompleted(createTransferEvent(
                wagon, resource, TransferEvent.TRANSFER_COMPLETED, TransferEvent.REQUEST_PUT, sourceFile));

        return progressAnswer;
    }

    protected TransferEvent createTransferEvent(
            Wagon wagon, Resource resource, int eventType, int requestType, File file) {
        TransferEvent transferEvent = new TransferEvent(wagon, resource, eventType, requestType);
        transferEvent.setLocalFile(file);
        return transferEvent;
    }

    protected int putFile() throws Exception {
        String content = TEST_CONTENT;
        putFile(resource, "test-resource", content);
        return content.length();
    }

    protected void getFile(int expectedSize) throws Exception {
        destFile = FileTestUtils.createUniqueFile(getName(), getName());
        destFile.deleteOnExit();

        Wagon wagon = getWagon();

        ProgressAnswer progressAnswer = replaceMockForGet(wagon, expectedSize);

        message("Getting test artifact from test repository " + testRepository);

        connectWagon(wagon);

        wagon.get(this.resource, destFile);

        disconnectWagon(wagon);

        verifyMock(progressAnswer, expectedSize);
    }

    /** @deprecated Assert the number of bytes reported to the progress listener directly. */
    @Deprecated
    protected void verifyMock(ProgressAnswer progressAnswer, int length) {
        assertEquals(length, progressAnswer.getSize());
    }

    protected void disconnectWagon(Wagon wagon) throws ConnectionException {
        wagon.removeTransferListener(mockTransferListener);

        wagon.removeTransferListener(checksumObserver);

        wagon.disconnect();
    }

    protected void connectWagon(Wagon wagon) throws ConnectionException, AuthenticationException {
        wagon.addTransferListener(checksumObserver);

        wagon.addTransferListener(mockTransferListener);

        wagon.connect(testRepository, getAuthInfo());
    }

    /**
     *
     * some test (mock on transfertprogress call) relies on the fact that InputStream #read(byte[] b, int off, int len)
     * read all bytes. But javadoc says: ""
     */
    protected boolean assertOnTransferProgress() {
        return false;
    }

    protected ProgressAnswer replaceMockForGet(Wagon wagon, int expectedSize) {
        Resource resource = new Resource(this.resource);
        mockTransferListener.transferInitiated(createTransferEvent(
                wagon, resource, TransferEvent.TRANSFER_INITIATED, TransferEvent.REQUEST_GET, destFile));
        resource = new Resource(this.resource);
        resource.setContentLength(getExpectedContentLengthOnGet(expectedSize));
        resource.setLastModified(getExpectedLastModifiedOnGet(testRepository, resource));
        TransferEvent te =
                createTransferEvent(wagon, resource, TransferEvent.TRANSFER_STARTED, TransferEvent.REQUEST_GET, null);
        mockTransferListener.transferStarted(te);
        ProgressAnswer progressAnswer = new ProgressAnswer();
        doAnswer(progressAnswer)
                .when(mockTransferListener)
                .transferProgress(
                        eq(new TransferEvent(
                                wagon, resource, TransferEvent.TRANSFER_PROGRESS, TransferEvent.REQUEST_GET)),
                        any(byte[].class),
                        anyInt());

        mockTransferListener.transferCompleted(createTransferEvent(
                wagon, resource, TransferEvent.TRANSFER_COMPLETED, TransferEvent.REQUEST_GET, destFile));

        return progressAnswer;
    }

    protected int getExpectedContentLengthOnGet(int expectedSize) {
        return expectedSize;
    }

    protected long getExpectedLastModifiedOnGet(Repository repository, Resource resource) {
        // default implementation - prone to failing if the time between test file creation and completion of putFile()
        // cross the "second" boundary, causing the "remote" and local files to have different times.

        return sourceFile.lastModified();
    }

    protected void fileRoundTripTesting() throws Exception {
        message("File round trip testing ...");

        int expectedSize = putFile();

        assertNotNull(checksumObserver.getActualChecksum(), "check checksum is not null");

        assertEquals(TEST_CKSUM, checksumObserver.getActualChecksum(), "compare checksums");

        checksumObserver = new ChecksumObserver();

        getFile(expectedSize);

        assertNotNull(checksumObserver.getActualChecksum(), "check checksum is not null");

        assertEquals(TEST_CKSUM, checksumObserver.getActualChecksum(), "compare checksums");

        // Now compare the contents of the artifact that was placed in
        // the repository with the contents of the artifact that was
        // retrieved from the repository.

        byte[] sourceContent = Files.readAllBytes(sourceFile.toPath());
        byte[] destContent = Files.readAllBytes(destFile.toPath());
        assertArrayEquals(sourceContent, destContent);
    }

    // ----------------------------------------------------------------------
    //
    // ----------------------------------------------------------------------

    protected Repository createFileRepository(String url) {
        File path = new File(url.substring(7));

        path.mkdirs();

        Repository repository = new Repository();

        repository.setUrl(url);

        return repository;
    }

    protected static String cksum(String content) {
        String checkSum;
        try {
            ChecksumObserver obs = new ChecksumObserver();
            byte[] buf = content.getBytes(StandardCharsets.ISO_8859_1);
            obs.transferProgress(null, buf, buf.length);
            obs.transferCompleted(null);
            checkSum = obs.getActualChecksum();
        } catch (Exception e) {
            checkSum = null;
        }
        return checkSum;
    }
}
