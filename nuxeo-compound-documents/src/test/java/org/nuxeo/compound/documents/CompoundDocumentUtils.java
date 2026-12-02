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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;

import org.nuxeo.common.utils.ZipUtils;
import org.nuxeo.ecm.core.api.Blob;
import org.nuxeo.ecm.core.api.Blobs;
import org.nuxeo.ecm.core.api.CoreSession;
import org.nuxeo.ecm.core.api.DocumentModel;
import org.nuxeo.ecm.core.api.PathRef;
import org.nuxeo.ecm.core.api.impl.blob.FileBlob;
import org.nuxeo.runtime.api.Framework;

/** @since 2021.0 */
@SuppressWarnings("ProtectedMemberInFinalClass")
public final class CompoundDocumentUtils {

    static final String COMPOUND_DOCTYPE = "CompoundDocument";

    static final String COMPOUND_FOLDER_DOCTYPE = "CompoundDocumentFolder";

    private CompoundDocumentUtils() {
        // Utility class
    }

    protected static Blob getTestArchive() throws IOException {
        File[] sources = new File(
                CompoundDocumentUtils.class.getResource("/files/defaultCompound").getPath()).listFiles();
        return getArchive("test.zip", sources);
    }

    /**
     * @param filename the blob filename, may be {@code null} or have no {@code .zip} extension
     * @param mimeType the blob mime type, may be {@code null}
     */
    protected static Blob getTestArchive(String filename, String mimeType) throws IOException {
        Blob blob = getTestArchive();
        blob.setFilename(filename);
        blob.setMimeType(mimeType);
        return blob;
    }

    protected static Blob getNestedTestArchives() throws IOException {
        File source = getTestArchive().getFile();
        return getArchive("nest.zip", source);
    }

    protected static Blob getPreviewTestArchive() throws IOException {
        File[] sources = new File(
                CompoundDocumentUtils.class.getResource("/files/previewCompound").getPath()).listFiles();
        return getArchive("testWithPreview.zip", sources);
    }

    private static Blob getArchive(String filename, File... sources) throws IOException {
        File newZip = Framework.createTempFile("test", ".zip");
        ZipUtils.zip(sources, newZip);
        var blob = Blobs.createBlob(newZip);
        blob.setFilename(filename);
        return blob;
    }

    protected static Blob getBadArchive() throws IOException {
        Blob blob = new FileBlob(Framework.createTempFile("test", ".zip"));
        blob.setFilename("test.zip");
        return blob;
    }

    protected static void assertCompoundDocument(DocumentModel doc) {
        assertCompoundDocument(doc, COMPOUND_DOCTYPE, COMPOUND_FOLDER_DOCTYPE);
    }

    protected static void assertCompoundDocument(DocumentModel doc, String expectedCompoundDocType,
            String expectedCompoundFolderDocType) {
        CoreSession session = doc.getCoreSession();
        // assert structure
        assertEquals(expectedCompoundDocType, doc.getType());
        assertTrue(doc.hasFacet(COMPOUND_DOCTYPE));
        String parent = doc.getPathAsString();
        assertEquals(expectedCompoundFolderDocType, session.getDocument(new PathRef(parent + "/a")).getType());
        assertEquals(expectedCompoundFolderDocType, session.getDocument(new PathRef(parent + "/a/b")).getType());

        // assert files
        assertEquals("Note", session.getDocument(new PathRef(parent + "/a.txt")).getType());
        assertEquals("Note", session.getDocument(new PathRef(parent + "/a/b.txt")).getType());
        assertEquals("Note", session.getDocument(new PathRef(parent + "/a/b/c.txt")).getType());

        // assert unallowed files are filtered
        // based on equality
        assertFalse(session.exists(new PathRef(parent + "/a/desktop.ini")));
        // based on regex match
        assertFalse(session.exists(new PathRef(parent + "/a/b/.hidden_file")));
    }

}
