package mailuo.workbench.ai.conversation;
import static org.junit.jupiter.api.Assertions.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.zip.*;
import mailuo.workbench.ai.conversation.adapter.out.document.ChatDocumentReader;
import org.apache.pdfbox.pdmodel.*;
import org.junit.jupiter.api.Test;
class ChatDocumentReaderTests {
  final ChatDocumentReader reader=new ChatDocumentReader();
  byte[] docx(String xml)throws Exception{var bytes=new ByteArrayOutputStream();try(var zip=new ZipOutputStream(bytes)){zip.putNextEntry(new ZipEntry("word/document.xml"));zip.write(xml.getBytes(StandardCharsets.UTF_8));zip.closeEntry();}return bytes.toByteArray();}
  @Test void readsChineseUtf8AndLegacyTextAndMarksActualTruncation(){
    assertEquals("项目复盘",reader.read("记录.md","项目复盘".getBytes(StandardCharsets.UTF_8)).text());
    assertEquals("项目复盘",reader.read("记录.txt","项目复盘".getBytes(java.nio.charset.Charset.forName("GB18030"))).text());
    var result=reader.read("large.txt","甲".repeat(12001).getBytes(StandardCharsets.UTF_8));assertTrue(result.truncated());assertEquals(12000,result.text().length());
  }
  @Test void docxParagraphsReadableButExternalEntitiesNeverRead()throws Exception{
    var result=reader.read("资料.docx",docx("<w:document xmlns:w='x'><w:p><w:r><w:t>目标核对</w:t></w:r></w:p></w:document>"));assertEquals("目标核对",result.text());
    var malicious=docx("<!DOCTYPE x [<!ENTITY secret SYSTEM 'file:///C:/Windows/win.ini'>]><w:document xmlns:w='x'><w:p><w:t>&secret;</w:t></w:p></w:document>");
    assertThrows(IllegalArgumentException.class,()->reader.read("危险.docx",malicious));
  }
  @Test void rejectsEmptyCorruptUnsupportedAndPaths(){
    assertThrows(IllegalArgumentException.class,()->reader.read("x.txt",new byte[0]));
    assertThrows(IllegalArgumentException.class,()->reader.read("x.pdf","坏文件".getBytes(StandardCharsets.UTF_8)));
    assertThrows(IllegalArgumentException.class,()->reader.read("x.exe",new byte[]{1}));
    assertThrows(IllegalArgumentException.class,()->reader.read("../x.txt",new byte[]{1}));
    assertThrows(IllegalArgumentException.class,()->reader.read("x.txt",new byte[10*1024*1024+1]));
  }
  @Test void scannedPdfDoesNotFabricateOcr()throws Exception{
    var bytes=new ByteArrayOutputStream();try(var pdf=new PDDocument()){pdf.addPage(new PDPage());pdf.save(bytes);}
    assertTrue(assertThrows(IllegalArgumentException.class,()->reader.read("扫描.pdf",bytes.toByteArray())).getMessage().contains("扫描PDF"));
  }
}
