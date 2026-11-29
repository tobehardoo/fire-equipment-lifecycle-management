package com.firesafety.service;

import com.firesafety.service.FacilityCaseService.ArchivedAttachment;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public final class FacilityEvidenceZip {
    private static final LocalDateTime ENTRY_TIME = LocalDateTime.of(2000, 1, 1, 0, 0);

    private FacilityEvidenceZip() {
    }

    public static byte[] create(String frozenManifest, List<ArchivedAttachment> attachments) throws IOException {
        var buffer = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(buffer, StandardCharsets.UTF_8)) {
            write(zip, "manifest.json", frozenManifest.getBytes(StandardCharsets.UTF_8));
            for (var attachment : attachments.stream().sorted(Comparator.comparingLong(ArchivedAttachment::id)).toList()) {
                String file = attachment.name().replaceAll("[^\\p{L}\\p{N}._-]", "_");
                write(zip, "attachments/" + attachment.id() + "-" + file, attachment.content());
            }
        }
        return buffer.toByteArray();
    }

    private static void write(ZipOutputStream zip, String name, byte[] content) throws IOException {
        var entry = new ZipEntry(name);
        entry.setTimeLocal(ENTRY_TIME);
        zip.putNextEntry(entry);
        zip.write(content);
        zip.closeEntry();
    }
}
