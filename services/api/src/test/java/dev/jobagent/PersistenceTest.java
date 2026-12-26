package dev.jobagent;
import dev.jobagent.storage.Store;
import dev.jobagent.resume.ResumeService;
import com.fasterxml.jackson.databind.json.JsonMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockMultipartFile;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PersistenceTest {
    @Test void extractsPdfAndDocx() throws Exception {
        var mapper=JsonMapper.builder().findAndAddModules().build();
        var store=new Store(new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:uploads;DB_CLOSE_DELAY=-1","sa","")),mapper);
        var service=new ResumeService(store);
        var output=new java.io.ByteArrayOutputStream();
        try(var document=new org.apache.pdfbox.pdmodel.PDDocument()) {
            var page=new org.apache.pdfbox.pdmodel.PDPage(); document.addPage(page);
            try(var content=new org.apache.pdfbox.pdmodel.PDPageContentStream(document,page)) {
                content.beginText();content.setFont(new org.apache.pdfbox.pdmodel.font.PDType1Font(org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName.HELVETICA),12);
                content.newLineAtOffset(40,700);content.showText("Java Spark SQL data engineer eight years experience");content.endText();
            }
            document.save(output);
        }
        assertTrue(service.upload(new MockMultipartFile("file","resume.pdf","application/pdf",output.toByteArray())).text().contains("Java Spark"));
        output.reset();
        try(var zip=new java.util.zip.ZipOutputStream(output)) {
            zip.putNextEntry(new java.util.zip.ZipEntry("word/document.xml"));
            zip.write("<w:document xmlns:w='urn:test'><w:body><w:p><w:r><w:t>Java Spark SQL data engineer eight years experience</w:t></w:r></w:p></w:body></w:document>".getBytes());zip.closeEntry();
        }
        assertTrue(service.upload(new MockMultipartFile("file","resume.docx","application/octet-stream",output.toByteArray())).text().contains("Java Spark"));
    }
    @Test void fileDatabaseReopensAndResumeValidation() throws Exception {
        var directory=java.nio.file.Files.createTempDirectory("jobagent-db");
        String url="jdbc:h2:file:"+directory.resolve("test");
        var mapper=JsonMapper.builder().findAndAddModules().build();
        var first=new Store(new JdbcTemplate(new DriverManagerDataSource(url,"sa","")),mapper);
        var service=new ResumeService(first);
        var resume=service.upload(new MockMultipartFile("file","resume.txt","text/plain","Java Spark SQL engineer with 8 years of experience".getBytes()));
        assertNull(resume.originalBase64());
        var reopened=new Store(new JdbcTemplate(new DriverManagerDataSource(url,"sa","")),mapper);
        assertEquals(resume.text(),reopened.get("resume",resume.id(),ResumeService.Resume.class).text());
        assertNotNull(reopened.get("resume",resume.id(),ResumeService.Resume.class).originalBase64());
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service.upload(new MockMultipartFile("file","bad.pdf","application/pdf","not pdf".getBytes())));
        java.nio.file.Files.deleteIfExists(directory.resolve("test.mv.db"));
        java.nio.file.Files.deleteIfExists(directory.resolve("test.trace.db"));
        java.nio.file.Files.deleteIfExists(directory);
    }
}
