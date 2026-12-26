package dev.jobagent.resume;

import dev.jobagent.storage.Store;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import java.time.Instant;
import java.util.*;
import java.io.*;
import java.util.zip.ZipInputStream;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;

@Service
public class ResumeService {
    public record Resume(String id, String name, String text, Instant createdAt, String originalBase64) {}
    private final Store store;
    public ResumeService(Store store) { this.store = store; }
    public List<Resume> list() { return store.list("resume", Resume.class).stream().map(r -> new Resume(r.id(),r.name(),r.text(),r.createdAt(),null)).toList(); }
    public synchronized Resume upload(MultipartFile file) {
        try {
            if (file.getSize() > 5*1024*1024 || file.isEmpty()) throw new IOException();
            byte[] bytes = file.getBytes();
            String name = Optional.ofNullable(file.getOriginalFilename()).orElse("resume");
            String cacheKey="parsed-v1-"+HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes))+"-"+name.substring(name.lastIndexOf('.')+1).toLowerCase(Locale.ROOT);
            var cached=store.get("resume",cacheKey,Resume.class);
            if(cached!=null)return new Resume(cached.id(),name,cached.text(),cached.createdAt(),null);
            String text;
            if (name.toLowerCase(Locale.ROOT).endsWith(".pdf")) {
                try (var document = Loader.loadPDF(bytes)) {
                    if (document.getNumberOfPages() > 50) throw new IOException();
                    text = new PDFTextStripper().getText(document);
                }
            } else if (name.toLowerCase(Locale.ROOT).endsWith(".docx")) {
                text = docx(bytes);
            } else if (name.toLowerCase(Locale.ROOT).endsWith(".txt")) {
                text = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
            } else throw new IOException();
            text = text.strip();
            if (text.length() < 20 || text.length() > 20000) throw new IOException();
            var resume = new Resume(cacheKey, name, text, Instant.now(), Base64.getEncoder().encodeToString(bytes));
            store.put("resume",resume.id(),resume);
            return new Resume(resume.id(),name,text,resume.createdAt(),null);
        } catch (Exception e) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"请上传有效的文本型 PDF、DOCX 或 UTF-8 TXT（5MB 内、正文20–20000字符）；扫描件暂不支持OCR。"); }
    }
    private String docx(byte[] bytes) throws Exception {
        try (var zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            java.util.zip.ZipEntry entry;
            while ((entry=zip.getNextEntry()) != null) {
                if (!entry.getName().equals("word/document.xml")) continue;
                byte[] xml=zip.readNBytes(2*1024*1024+1);
                if (xml.length>2*1024*1024) throw new IOException();
                var factory=javax.xml.parsers.DocumentBuilderFactory.newInstance();
                factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl",true);
                factory.setFeature("http://xml.org/sax/features/external-general-entities",false);
                factory.setFeature("http://xml.org/sax/features/external-parameter-entities",false);
                factory.setNamespaceAware(true);
                var doc=factory.newDocumentBuilder().parse(new ByteArrayInputStream(xml));
                var paragraphs=doc.getElementsByTagNameNS("*","p");
                StringBuilder result=new StringBuilder();
                for(int i=0;i<paragraphs.getLength();i++) result.append(paragraphs.item(i).getTextContent()).append('\n');
                return result.toString();
            }
        }
        throw new IOException();
    }
}
