/*
 * (C) Copyright 2022 Nuxeo (http://nuxeo.com/) and others.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 */
package org.nuxeo.compound.documents;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.nuxeo.compound.documents.CompoundDocumentUtils.COMPOUND_DOCTYPE;
import static org.nuxeo.compound.documents.CompoundDocumentUtils.COMPOUND_FOLDER_DOCTYPE;
import static org.nuxeo.compound.documents.CompoundDocumentUtils.assertCompoundDocument;
import static org.nuxeo.compound.documents.CompoundDocumentUtils.getBadArchive;
import static org.nuxeo.compound.documents.CompoundDocumentUtils.getNestedTestArchives;
import static org.nuxeo.compound.documents.CompoundDocumentUtils.getPreviewTestArchive;
import static org.nuxeo.compound.documents.CompoundDocumentUtils.getTestArchive;
import static org.nuxeo.compound.documents.constants.CompoundDocumentConstants.COMPOUND_DOCTYPE_DETECTION_OPERATION;
import static org.nuxeo.compound.documents.constants.CompoundDocumentConstants.COMPOUND_FOLDER_DOCTYPE_DETECTION_OPERATION;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipOutputStream;

import jakarta.inject.Inject;

import org.apache.commons.io.FilenameUtils;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.nuxeo.ecm.automation.OperationException;
import org.nuxeo.ecm.core.api.Blob;
import org.nuxeo.ecm.core.api.Blobs;
import org.nuxeo.ecm.core.api.CoreSession;
import org.nuxeo.ecm.core.api.DocumentModel;
import org.nuxeo.ecm.core.api.NuxeoException;
import org.nuxeo.ecm.core.api.PathRef;
import org.nuxeo.ecm.core.api.impl.blob.ByteArrayBlob;
import org.nuxeo.ecm.core.api.thumbnail.ThumbnailService;
import org.nuxeo.ecm.core.schema.SchemaManager;
import org.nuxeo.ecm.core.test.annotations.Granularity;
import org.nuxeo.ecm.core.test.annotations.RepositoryConfig;
import org.nuxeo.ecm.platform.filemanager.api.FileImporterContext;
import org.nuxeo.ecm.platform.filemanager.api.FileManager;
import org.nuxeo.runtime.api.Framework;
import org.nuxeo.runtime.test.runner.Deploy;
import org.nuxeo.runtime.test.runner.Features;
import org.nuxeo.runtime.test.runner.FeaturesRunner;
import org.nuxeo.runtime.test.runner.TransactionalFeature;

/** @since 2021.0 */
@RunWith(FeaturesRunner.class)
@Features(CompoundDocumentsFeature.class)
@RepositoryConfig(cleanup = Granularity.METHOD)
public class TestCompoundDocumentImporter {

    @Inject
    protected CoreSession session;

    @Inject
    protected FileManager fileManager;

    @Inject
    protected ThumbnailService thumbnailService;

    @Inject
    protected TransactionalFeature txFeature;

    @Test
    public void testCreateCompoundDocument() throws IOException {
        Blob blob = getTestArchive();
        FileImporterContext context = FileImporterContext.builder(session, blob, "/").build();

        DocumentModel doc = fileManager.createOrUpdateDocument(context);

        assertCompoundDocument(doc);
    }

    @Test
    public void testCreateCompoundDocumentWithoutZipExtension() throws IOException {
        Blob blob = getTestArchive("test", null);
        FileImporterContext context = FileImporterContext.builder(session, blob, "/").build();

        DocumentModel doc = fileManager.createOrUpdateDocument(context);

        assertCompoundDocument(doc);
    }

    @Test
    public void testCreateCompoundDocumentAsOctetStream() throws IOException {
        Blob blob = getTestArchive("test", "application/octet-stream");
        FileImporterContext context = FileImporterContext.builder(session, blob, "/").build();

        DocumentModel doc = fileManager.createOrUpdateDocument(context);

        assertCompoundDocument(doc);
    }

    @Test
    public void testCreateCompoundDocumentFromBigArchiveAsOctetStream() throws IOException {
        // bigger than the size limit up to which the mimetype registry scans the content
        File zip = Framework.createTempFile("big", ".zip");
        byte[] content = new byte[11 * 1024 * 1024];
        new Random(42).nextBytes(content);
        try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(zip))) {
            out.putNextEntry(new ZipEntry("big.bin"));
            out.write(content);
            out.closeEntry();
        }
        Blob blob = Blobs.createBlob(zip, "application/octet-stream", null, "big");
        FileImporterContext context = FileImporterContext.builder(session, blob, "/").build();

        DocumentModel doc = fileManager.createOrUpdateDocument(context);

        assertEquals(COMPOUND_DOCTYPE, doc.getType());
        assertNotNull(session.getDocument(new PathRef(doc.getPathAsString() + "/big.bin")));
    }

    @Test
    public void testOctetStreamZipBasedFormatIsNotCompound() throws IOException {
        // a docx is a zip, it must be kept as a file
        Blob blob = getTestArchive("report.docx", "application/octet-stream");
        FileImporterContext context = FileImporterContext.builder(session, blob, "/").build();

        DocumentModel doc = fileManager.createOrUpdateDocument(context);

        assertEquals("File", doc.getType());
    }

    @Test
    public void testBigOctetStreamZipBasedFormatWithoutExtensionIsNotCompound() throws IOException {
        // bigger than the mimetype registry scan limit and without extension, only the content tells it is a docx
        File zip = Framework.createTempFile("big-docx", ".zip");
        byte[] content = new byte[11 * 1024 * 1024];
        new Random(42).nextBytes(content);
        try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(zip))) {
            out.putNextEntry(new ZipEntry("[Content_Types].xml"));
            out.write("<Types/>".getBytes(UTF_8));
            out.closeEntry();
            out.putNextEntry(new ZipEntry("word/document.xml"));
            out.write(content);
            out.closeEntry();
        }
        Blob blob = Blobs.createBlob(zip, "application/octet-stream", null, "report");
        FileImporterContext context = FileImporterContext.builder(session, blob, "/").build();

        DocumentModel doc = fileManager.createOrUpdateDocument(context);

        assertEquals("File", doc.getType());
    }

    @Test
    public void testOctetStreamZipWithPlainMimetypeEntryIsCompound() throws IOException {
        // an entry named mimetype is not enough to tell a document format, its content is checked
        Blob blob = createOctetStreamZip("report", "mimetype", "text/plain");
        FileImporterContext context = FileImporterContext.builder(session, blob, "/").build();

        DocumentModel doc = fileManager.createOrUpdateDocument(context);

        assertEquals(COMPOUND_DOCTYPE, doc.getType());
    }

    @Test
    public void testOctetStreamOdfWithoutExtensionIsNotCompound() throws IOException {
        Blob blob = createOctetStreamZip("report", "mimetype", "application/vnd.oasis.opendocument.text");
        FileImporterContext context = FileImporterContext.builder(session, blob, "/").build();

        DocumentModel doc = fileManager.createOrUpdateDocument(context);

        assertEquals("File", doc.getType());
    }

    @Test
    public void testOctetStreamZipBasedFormatWithLateContentTypesEntryIsNotCompound() throws IOException {
        // [Content_Types].xml is not required to be among the first entries of an OOXML package
        Map<String, String> entries = new LinkedHashMap<>();
        for (int i = 0; i < 8; i++) {
            entries.put("word/part" + i + ".xml", "<p/>");
        }
        entries.put("[Content_Types].xml", "<Types/>");
        Blob blob = createOctetStreamZip("report", entries);
        FileImporterContext context = FileImporterContext.builder(session, blob, "/").build();

        DocumentModel doc = fileManager.createOrUpdateDocument(context);

        assertEquals("File", doc.getType());
    }

    @Test
    public void testBlobWithoutFileKeepsZipBasedFormatAsFile() throws IOException {
        // [Content_Types].xml is the last entry of a zip that is not backed by a file
        Map<String, String> entries = new LinkedHashMap<>();
        for (int i = 0; i < 8; i++) {
            entries.put("word/part" + i + ".xml", "<p/>");
        }
        entries.put("[Content_Types].xml", "<Types/>");
        Blob blob = withoutFile(createOctetStreamZip("report", entries));
        assertNull(blob.getFile());
        FileImporterContext context = FileImporterContext.builder(session, blob, "/").build();

        DocumentModel doc = fileManager.createOrUpdateDocument(context);

        assertEquals("File", doc.getType());
    }

    @Test
    public void testBlobWithoutFileWithOdfMimetypeEntryIsNotCompound() throws IOException {
        Blob blob = withoutFile(createOctetStreamZip("report", "mimetype", "application/vnd.oasis.opendocument.text"));
        assertNull(blob.getFile());
        FileImporterContext context = FileImporterContext.builder(session, blob, "/").build();

        DocumentModel doc = fileManager.createOrUpdateDocument(context);

        assertEquals("File", doc.getType());
    }

    @Test
    public void testBlobWithoutFileIsImportedAsCompoundDocument() throws IOException {
        Blob blob = withoutFile(getTestArchive("test", "application/octet-stream"));
        assertNull(blob.getFile());
        FileImporterContext context = FileImporterContext.builder(session, blob, "/").build();

        DocumentModel doc = fileManager.createOrUpdateDocument(context);

        assertCompoundDocument(doc);
    }

    /** Same content as the given blob, but not backed by a file. */
    protected Blob withoutFile(Blob blob) throws IOException {
        Blob copy = new ByteArrayBlob(blob.getByteArray(), blob.getMimeType());
        copy.setFilename(blob.getFilename());
        return copy;
    }

    protected Blob createOctetStreamZip(String filename, String firstEntryName, String firstEntryContent)
            throws IOException {
        Map<String, String> entries = new LinkedHashMap<>();
        entries.put(firstEntryName, firstEntryContent);
        entries.put("a.txt", "a");
        return createOctetStreamZip(filename, entries);
    }

    protected Blob createOctetStreamZip(String filename, Map<String, String> entries) throws IOException {
        File zip = Framework.createTempFile("entries", ".zip");
        try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(zip))) {
            for (Map.Entry<String, String> entry : entries.entrySet()) {
                out.putNextEntry(new ZipEntry(entry.getKey()));
                out.write(entry.getValue().getBytes(UTF_8));
                out.closeEntry();
            }
        }
        return Blobs.createBlob(zip, "application/octet-stream", null, filename);
    }

    @Test
    public void testOctetStreamThatIsNotAnArchiveIsNotCompound() throws IOException {
        Blob blob = Blobs.createBlob("not an archive", "application/octet-stream", null, "data.bin");
        FileImporterContext context = FileImporterContext.builder(session, blob, "/").build();

        DocumentModel doc = fileManager.createOrUpdateDocument(context);

        assertEquals("File", doc.getType());
    }

    // usdz, kmz... are zips too, only blobs without extension or with a zip one are imported as compound documents

    @Test
    public void testOctetStreamUsdzIsNotCompound() throws IOException {
        assertOctetStreamZipIsFile("model.usdz");
    }

    @Test
    public void testOctetStreamKmzIsNotCompound() throws IOException {
        assertOctetStreamZipIsFile("map.kmz");
    }

    @Test
    public void testOctetStreamZipWithUnknownExtensionIsNotCompound() throws IOException {
        assertOctetStreamZipIsFile("data.bin");
    }

    protected void assertOctetStreamZipIsFile(String filename) throws IOException {
        Blob blob = getTestArchive(filename, "application/octet-stream");
        FileImporterContext context = FileImporterContext.builder(session, blob, "/").build();

        DocumentModel doc = fileManager.createOrUpdateDocument(context);

        assertEquals("File", doc.getType());
    }

    @Test
    public void testOctetStreamZipWithZipExtensionIsCompound() throws IOException {
        Blob blob = getTestArchive("archive.ZIP", "application/octet-stream");
        FileImporterContext context = FileImporterContext.builder(session, blob, "/").build();

        DocumentModel doc = fileManager.createOrUpdateDocument(context);

        assertCompoundDocument(doc);
    }

    @Test
    @Deploy("org.nuxeo.compound.documents:custom-importer-contrib.xml")
    public void testNextImporterHandlesOctetStreamThatIsNotAnArchive() throws IOException {
        Blob blob = Blobs.createBlob("not an archive", "application/octet-stream", null, "data.bin");
        FileImporterContext context = FileImporterContext.builder(session, blob, "/").build();

        DocumentModel doc = fileManager.createOrUpdateDocument(context);

        assertEquals("Note", doc.getType());
    }

    @Test
    @Deploy("org.nuxeo.compound.documents:custom-importer-contrib.xml")
    public void testOctetStreamArchiveIsStillCompoundWithNextImporterDeployed() throws IOException {
        Blob blob = getTestArchive("test", "application/octet-stream");
        FileImporterContext context = FileImporterContext.builder(session, blob, "/").build();

        DocumentModel doc = fileManager.createOrUpdateDocument(context);

        assertCompoundDocument(doc);
    }

    @Test
    public void testCompoundDocumentTypesDeclareAllowedSubtypes() {
        SchemaManager schemaManager = Framework.getService(SchemaManager.class);
        for (String type : List.of(COMPOUND_DOCTYPE, COMPOUND_FOLDER_DOCTYPE)) {
            Collection<String> subtypes = schemaManager.getAllowedSubTypes(type);
            assertTrue(type + " should allow " + COMPOUND_FOLDER_DOCTYPE, subtypes.contains(COMPOUND_FOLDER_DOCTYPE));
            assertTrue(type + " should allow File", subtypes.contains("File"));
        }
    }

    @Test
    @Deploy("org.nuxeo.compound.documents:operations-test-contrib.xml")
    public void testCreateCompoundDocumentWithPreviewAsThumbnail() throws IOException {
        Blob blob = getPreviewTestArchive();
        FileImporterContext context = FileImporterContext.builder(session, blob, "/").build();

        DocumentModel doc = fileManager.createOrUpdateDocument(context);
        txFeature.nextTransaction();

        var previewId = doc.getPropertyValue("cp:preview");
        assertNotNull(previewId);
        var preview = session.getDocument(new PathRef(doc.getPathAsString(), "preview.png"));
        assertNotNull(preview);
        assertEquals("preview.png", preview.getName());
        assertEquals(preview.getId(), previewId);
        var thumbnailBlob = thumbnailService.getThumbnail(doc, session);
        assertNotNull(thumbnailBlob);
        var previewBlob = thumbnailService.getThumbnail(preview, session);
        assertEquals(previewBlob, thumbnailBlob);
    }

    @Test
    public void testBadArchive() throws IOException {
        Blob blob = getBadArchive();
        FileImporterContext context = FileImporterContext.builder(session, blob, "/").build();

        NuxeoException e = assertThrows(NuxeoException.class, () -> fileManager.createOrUpdateDocument(context));

        String compoundDocName = FilenameUtils.removeExtension(blob.getFilename());
        assertEquals(String.format("Failed to create compound document for archive: %s.zip in parent: %s",
                compoundDocName, context.getParentPath()), e.getMessage());
        ZipException cause = (ZipException) e.getCause();
        assertEquals("zip file is empty", cause.getMessage());
        assertNull(cause.getCause());
    }

    @Test
    @Deploy("org.nuxeo.compound.documents:operations-test-contrib.xml")
    public void testCustomCompoundDocumentType() throws IOException {
        Blob blob = getTestArchive();
        FileImporterContext context = FileImporterContext.builder(session, blob, "/").build();

        DocumentModel doc = fileManager.createOrUpdateDocument(context);
        assertCompoundDocument(doc, "CustomCompoundDocument", "CustomCompoundDocumentFolder");
    }

    @Test
    @Deploy("org.nuxeo.compound.documents:bad-compound-document-operation-contrib.xml")
    public void testBadCustomCompoundDocumentType() throws IOException {
        Blob blob = getTestArchive();
        FileImporterContext context = FileImporterContext.builder(session, blob, "/").build();

        NuxeoException e = assertThrows(NuxeoException.class, () -> fileManager.createOrUpdateDocument(context));

        String expected = String.format("Error while running script: %s for input: %s",
                COMPOUND_DOCTYPE_DETECTION_OPERATION, session.getRootDocument());
        assertEquals(expected, e.getMessage());
        OperationException cause = (OperationException) e.getCause();
        assertEquals("Failed to invoke operation " + COMPOUND_DOCTYPE_DETECTION_OPERATION, cause.getMessage());
    }

    @Test
    @Deploy("org.nuxeo.compound.documents:bad-compound-document-folder-operation-contrib.xml")
    public void testBadCustomCompoundDocumentFolderType() throws IOException {
        Blob blob = getTestArchive();
        FileImporterContext context = FileImporterContext.builder(session, blob, "/").build();

        NuxeoException e = assertThrows(NuxeoException.class, () -> fileManager.createOrUpdateDocument(context));

        String expectedPrefix = String.format("Error while running script: %s for input: ",
                COMPOUND_FOLDER_DOCTYPE_DETECTION_OPERATION);
        assertTrue(e.getMessage().startsWith(expectedPrefix));
        OperationException cause = (OperationException) e.getCause();
        assertEquals("Failed to invoke operation " + COMPOUND_FOLDER_DOCTYPE_DETECTION_OPERATION, cause.getMessage());
    }

    @Test
    public void testCreateNestedCompoundDocuments() throws IOException {
        Blob blob = getNestedTestArchives();
        FileImporterContext context = FileImporterContext.builder(session, blob, "/").build();

        DocumentModel doc = fileManager.createOrUpdateDocument(context);

        assertEquals("nest", doc.getName());
        assertTrue(doc.hasFacet(COMPOUND_DOCTYPE));
        var children = session.getChildren(doc.getRef());
        assertEquals(1, children.size());
        var nested = session.getDocument(children.get(0).getRef());
        assertCompoundDocument(nested);
    }
}
