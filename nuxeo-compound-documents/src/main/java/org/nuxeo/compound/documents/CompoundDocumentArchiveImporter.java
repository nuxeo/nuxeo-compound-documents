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

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;

import org.apache.commons.io.FilenameUtils;
import org.apache.commons.lang3.StringUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.nuxeo.compound.documents.service.CompoundDocumentService;
import org.nuxeo.ecm.core.api.Blob;
import org.nuxeo.ecm.core.api.DocumentModel;
import org.nuxeo.ecm.platform.filemanager.api.FileImporterContext;
import org.nuxeo.ecm.platform.filemanager.service.extension.DefaultFileImporter;
import org.nuxeo.ecm.platform.mimetype.interfaces.MimetypeRegistry;
import org.nuxeo.runtime.api.Framework;

/** @since 2021.0 */
public class CompoundDocumentArchiveImporter extends DefaultFileImporter {

    private static final long serialVersionUID = 1L;

    private static final Logger log = LogManager.getLogger(CompoundDocumentArchiveImporter.class);

    private static final String ZIP_MIMETYPE = "application/zip";

    private static final String OCTET_STREAM_MIMETYPE = "application/octet-stream";

    /** Entries identifying OOXML (docx, xlsx...) and IDML. */
    private static final Set<String> DOCUMENT_FORMAT_ENTRIES = Set.of("[Content_Types].xml", "designmap.xml");

    /** Entry holding the mimetype of ODF, EPUB and IDML, its name is too generic to be enough. */
    private static final String MIMETYPE_ENTRY = "mimetype";

    private static final int MAX_MIMETYPE_LENGTH = 128;

    private static final String ODF_MIMETYPE_PREFIX = "application/vnd.oasis.opendocument.";

    private static final Set<String> DOCUMENT_MIMETYPES = Set.of("application/epub+zip",
            "application/vnd.adobe.indesign-idml-package");

    private static final int ZIP_SIGNATURE_LENGTH = 4;

    private static final byte[] ZIP_LOCAL_FILE_SIGNATURE = { 'P', 'K', 3, 4 };

    private static final byte[] ZIP_EMPTY_ARCHIVE_SIGNATURE = { 'P', 'K', 5, 6 };

    @Override
    public DocumentModel createOrUpdate(FileImporterContext context) throws IOException {
        // the importer is also registered for application/octet-stream as the declared type is not sniffed, so make
        // sure the blob really is an archive and let the next importers handle anything else
        if (!isImportableArchive(context.getBlob())) {
            return null;
        }
        return Framework.getService(CompoundDocumentService.class)
                        .createCompoundDocument(context.getSession(), context.getParentPath(), context.getBlob());
    }

    /**
     * Checks the blob is a zip to import as a compound document: declared as such, or, for any other type, without an
     * extension or with a zip one, having a zip signature (the MimetypeRegistry does not scan big blobs) and not being
     * a more specific zip based format, such as docx or idml.
     */
    protected boolean isImportableArchive(Blob blob) throws IOException {
        if (ZIP_MIMETYPE.equals(blob.getMimeType())) {
            // an explicit zip declaration is honored, as it was before the importer handled octet-stream
            return true;
        }
        if (!hasNoExtensionOrZipExtension(blob.getFilename())) {
            // other extensions, such as jar, usdz or kmz, are zip based formats that are not compound documents
            return false;
        }
        try (InputStream is = blob.getStream()) {
            byte[] header = is.readNBytes(ZIP_SIGNATURE_LENGTH);
            if (!Arrays.equals(header, ZIP_LOCAL_FILE_SIGNATURE)
                    && !Arrays.equals(header, ZIP_EMPTY_ARCHIVE_SIGNATURE)) {
                return false;
            }
        }
        try {
            String mimeType = Framework.getService(MimetypeRegistry.class)
                                       .getMimetypeFromFilenameAndBlobWithDefault(
                                               StringUtils.defaultString(blob.getFilename()), blob, ZIP_MIMETYPE);
            if (!ZIP_MIMETYPE.equals(mimeType) && !OCTET_STREAM_MIMETYPE.equals(mimeType)) {
                return false;
            }
        } catch (Exception e) { // NOSONAR the specific type is unknown, the content is a zip
            log.debug("Could not detect the mimetype of blob: {}, checking its content", blob.getFilename(), e);
        }
        return !hasDocumentFormatEntry(blob);
    }

    protected boolean hasNoExtensionOrZipExtension(String filename) {
        String extension = FilenameUtils.getExtension(StringUtils.defaultString(filename));
        return extension.isEmpty() || "zip".equalsIgnoreCase(extension);
    }

    /**
     * Checks the zip for the entries identifying zip based document formats, as the registry can't tell them from the
     * name or the content when the blob has no extension and is big.
     */
    protected boolean hasDocumentFormatEntry(Blob blob) throws IOException {
        File file = blob.getFile();
        try {
            if (file != null) {
                return hasDocumentFormatEntry(file);
            }
            // not backed by a file: spool it to a temporary one, as looking the entries up in the central directory
            // does not decompress anything, unlike reading the zip as a stream. This only happens for blobs that
            // already look like a zip, and there is no size cap as there is no right answer above it: a docx would be
            // imported as a compound document, or a real zip as a file
            File tmpFile = Framework.createTempFile("compound-document-check", ".zip");
            try {
                try (InputStream is = blob.getStream()) {
                    Files.copy(is, tmpFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
                }
                return hasDocumentFormatEntry(tmpFile);
            } finally {
                Files.deleteIfExists(tmpFile.toPath());
            }
        } catch (ZipException e) {
            // not a readable archive, let the compound document creation report it
            return false;
        }
    }

    /** Looks the entries up in the central directory of the zip, whatever their position. */
    protected boolean hasDocumentFormatEntry(File file) throws IOException {
        try (ZipFile zip = new ZipFile(file)) {
            for (String name : DOCUMENT_FORMAT_ENTRIES) {
                if (zip.getEntry(name) != null) {
                    return true;
                }
            }
            ZipEntry mimeTypeEntry = zip.getEntry(MIMETYPE_ENTRY);
            if (mimeTypeEntry != null) {
                try (InputStream is = zip.getInputStream(mimeTypeEntry)) {
                    return isDocumentMimeType(is.readNBytes(MAX_MIMETYPE_LENGTH));
                }
            }
            return false;
        }
    }

    protected boolean isDocumentMimeType(byte[] mimeTypeEntryContent) {
        String mimeType = new String(mimeTypeEntryContent, UTF_8).trim();
        return mimeType.startsWith(ODF_MIMETYPE_PREFIX) || DOCUMENT_MIMETYPES.contains(mimeType);
    }
}
