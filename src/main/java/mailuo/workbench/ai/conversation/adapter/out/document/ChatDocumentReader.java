package mailuo.workbench.ai.conversation.adapter.out.document;

import java.io.*;
import java.nio.charset.*;
import java.util.Locale;
import java.util.zip.*;
import javax.xml.stream.*;
import mailuo.workbench.ai.conversation.api.ConversationAttachments;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;

public final class ChatDocumentReader implements ConversationAttachments {
  private static final int LIMIT = 12000;
  public Preview read(String filename, byte[] bytes) {
    if (filename == null || filename.isBlank() || filename.length() > 240 || filename.chars().anyMatch(Character::isISOControl) || filename.contains("/") || filename.contains("\\")
        || bytes == null || bytes.length == 0 || bytes.length > 10 * 1024 * 1024) throw new IllegalArgumentException("请选择不超过10MB的对话附件");
    String name = filename.toLowerCase(Locale.ROOT), text;
    try {
      if (name.endsWith(".pdf")) {
        try (var document = Loader.loadPDF(bytes)) {
          if (document.isEncrypted() || document.getNumberOfPages() > 150) throw new IllegalArgumentException("请使用未加密且不超过150页的PDF");
          var output = new StringBuilder();
          var stripper = new PDFTextStripper();
          for (int page = 1; page <= document.getNumberOfPages() && output.length() <= LIMIT; page++) {
            stripper.setStartPage(page); stripper.setEndPage(page); output.append("[第").append(page).append("页]\n").append(stripper.getText(document));
          }
          text = output.toString();
          if (text.replaceAll("\\[第\\d+页\\]|\\s", "").isBlank()) throw new IllegalArgumentException("这是扫描PDF，请先在业务原件入口完成文字识别，再引用识别结果");
        }
      } else if (name.endsWith(".docx")) {
        text = docx(bytes);
      } else if (name.matches(".*\\.(txt|md|csv|json|log)$")) {
        try { text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(java.nio.ByteBuffer.wrap(bytes)).toString(); }
        catch (CharacterCodingException legacy) { text = Charset.forName("GB18030").decode(java.nio.ByteBuffer.wrap(bytes)).toString(); }
      } else throw new IllegalArgumentException("对话附件支持PDF、DOCX、TXT、MD、CSV、JSON和LOG");
    } catch (IOException | XMLStreamException invalid) { throw new IllegalArgumentException("无法读取附件，请检查文件格式与内容", invalid); }
    text = text.replace("\u0000", "").strip();
    if (text.isBlank()) throw new IllegalArgumentException("附件中没有可读取的文字");
    return new Preview(filename, text.substring(0, Math.min(LIMIT, text.length())), text.length() > LIMIT);
  }
  private String docx(byte[] bytes) throws IOException, XMLStreamException {
    try (var zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
      for (ZipEntry entry; (entry = zip.getNextEntry()) != null;) {
        if (!entry.getName().equals("word/document.xml")) continue;
        var xml = zip.readNBytes(8 * 1024 * 1024 + 1);
        if (xml.length > 8 * 1024 * 1024) throw new IllegalArgumentException("DOCX内容过大");
        var factory = XMLInputFactory.newFactory(); factory.setProperty(XMLInputFactory.SUPPORT_DTD, false); factory.setProperty("javax.xml.stream.isSupportingExternalEntities", false);
        var reader = factory.createXMLStreamReader(new ByteArrayInputStream(xml));
        var text = new StringBuilder();
        try { while (reader.hasNext() && text.length() <= LIMIT) {
          int event = reader.next();
          if (event == XMLStreamConstants.START_ELEMENT && reader.getLocalName().equals("t")) text.append(reader.getElementText());
          if (event == XMLStreamConstants.END_ELEMENT && reader.getLocalName().equals("p")) text.append('\n');
        } } finally { reader.close(); }
        return text.toString();
      }
    }
    throw new IllegalArgumentException("DOCX缺少正文");
  }
}
