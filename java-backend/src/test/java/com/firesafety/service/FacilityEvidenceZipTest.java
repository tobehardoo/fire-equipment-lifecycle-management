package com.firesafety.service;

import com.firesafety.service.FacilityCaseService.ArchivedAttachment;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;

class FacilityEvidenceZipTest {
    @Test
    void packagesFrozenManifestAndEvidenceUsingEntryNamesWithoutTraversal() throws Exception {
        String manifest = "{\"caseId\":17,\"version\":2}";
        byte[] photo = {1, 2, 3};
        var attachments = List.of(new ArchivedAttachment(24, "../../现场.png", "image/png", photo));

        byte[] archive = FacilityEvidenceZip.create(manifest, attachments);
        assertThat(archive).containsExactly(FacilityEvidenceZip.create(manifest, attachments));
        try (var input = new ZipInputStream(new ByteArrayInputStream(archive), StandardCharsets.UTF_8)) {
            assertThat(input.getNextEntry().getName()).isEqualTo("manifest.json");
            assertThat(input.readAllBytes()).isEqualTo(manifest.getBytes(StandardCharsets.UTF_8));
            String entry = input.getNextEntry().getName();
            assertThat(entry).startsWith("attachments/24-").endsWith("现场.png").doesNotContain("../");
            assertThat(input.readAllBytes()).containsExactly(photo);
            assertThat(input.getNextEntry()).isNull();
        }
    }
}
