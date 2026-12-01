package mailuo.workbench.business.knowledge.adapter.out.document;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.function.BiFunction;
import javax.imageio.ImageIO;
import mailuo.workbench.business.knowledge.port.out.ProjectMaterialText;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.text.PDFTextStripper;

/** Project sources have an independent original. The extracted portion is always bounded. */
public final class ProjectSourceReader implements ProjectMaterialText {
  private static final int LIMIT = 12_000;
  private final BiFunction<String,byte[],Extracted> documents;
  private final BiFunction<PDDocument,Integer,List<String>> ocr;

  public ProjectSourceReader(BiFunction<String,byte[],Extracted> documents, BiFunction<PDDocument,Integer,List<String>> ocr) {
    this.documents = documents;
    this.ocr = ocr;
  }

  public Extracted read(String name, byte[] bytes) {
    try {
      String lower = name.toLowerCase(Locale.ROOT);
      if (lower.endsWith(".pdf")) {
        try (var pdf = Loader.loadPDF(bytes)) { return pages(pdf); }
      }
      if (lower.matches(".*\\.(jpe?g|png)$")) return image(bytes);
      return documents.apply(name,bytes);
    } catch (IllegalArgumentException | IllegalStateException | IOException failure) {
      return new Extracted("","未能读取正文，请核对原件或补充说明");
    }
  }

  private Extracted pages(PDDocument pdf) throws IOException {
    if (pdf.isEncrypted() || pdf.getNumberOfPages() > 150) throw new IllegalArgumentException();
    var stripper = new PDFTextStripper();
    var text = new StringBuilder();
    boolean partial = false;
    int scanned = 0;
    for (int page=1;page<=pdf.getNumberOfPages();page++) {
      if (text.length() >= LIMIT) { partial=true; break; }
      stripper.setStartPage(page);
      stripper.setEndPage(page);
      String part = stripper.getText(pdf).strip();
      if (part.isBlank()) {
        if (++scanned > 8) { partial=true; continue; }
        try {part=String.join("\n",ocr.apply(pdf,page)).strip();}
        catch (IllegalStateException unavailable) { partial=true; }
      }
      if (part.isBlank()) {partial=true;continue;}
      text.append("[第").append(page).append("页]\n").append(part).append('\n');
    }
    return bounded(text.toString().strip(),partial);
  }

  private Extracted image(byte[] bytes) throws IOException {
    try (var input=ImageIO.createImageInputStream(new ByteArrayInputStream(bytes));var pdf=new PDDocument()) {
      var readers=ImageIO.getImageReaders(input);
      if (!readers.hasNext()) throw new IllegalArgumentException();
      var reader=readers.next();
      try {
        reader.setInput(input,true,true);
        int width=reader.getWidth(0), height=reader.getHeight(0);
        if ((long)width*height>16_000_000 || width>16000 || height>16000) throw new IllegalArgumentException();
        var page=new PDPage(new PDRectangle(width,height));
        pdf.addPage(page);
        var image=reader.read(0);
        try (var canvas=new PDPageContentStream(pdf,page)) {
          canvas.drawImage(LosslessFactory.createFromImage(pdf,image),0,0,width,height);
        } finally {image.flush();}
        String text=String.join("\n",ocr.apply(pdf,1)).strip();
        return bounded(text,text.isBlank());
      } finally {reader.dispose();}
    }
  }

  private static Extracted bounded(String text,boolean partial) {
    return new Extracted(text.substring(0,Math.min(LIMIT,text.length())),
        partial || text.length()>LIMIT ? "有页面未能完整提取，请核对原件" : null);
  }
}
