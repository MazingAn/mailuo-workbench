package mailuo.workbench.business.contracts.adapter.out.document;

import mailuo.workbench.business.contracts.application.ContractReadingSkill;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import javax.imageio.ImageIO;
import mailuo.workbench.business.contracts.port.out.ContractModel;
import mailuo.workbench.platform.identity.api.Actor;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.pdmodel.PDDocument;
import tools.jackson.databind.json.JsonMapper;

/** Converts one original page into reviewable text through the company's authorised model route. */
final class ContractPageVision {
  private final ContractModel model;
  private final JsonMapper json;

  ContractPageVision(ContractModel model, JsonMapper json) {
    this.model = model;
    this.json = json;
  }

  java.util.Optional<ContractModel.Route> route(Actor actor) { return model.visionRoute(actor); }

  String transcribe(Actor actor, ContractModel.Route route, PDDocument pdf, PDFRenderer renderer, int page,
      String localText) throws IOException {
    var box = pdf.getPage(page - 1).getCropBox();
    float dpi = Math.min(300, 72f * 3600 / Math.max(box.getWidth(), box.getHeight()));
    var image = renderer.renderImageWithDPI(page - 1, dpi, ImageType.RGB);
    byte[] jpeg;
    try (var buffer = new ByteArrayOutputStream()) {
      if (!ImageIO.write(image, "jpg", buffer)) throw new IOException("无法编码合同原件页");
      jpeg = buffer.toByteArray();
    } finally {
      image.flush();
    }
    var reply = model.transcribe(actor, route, ContractReadingSkill.TRANSCRIBE_PAGE, "请逐行转录第 " + page + " 页。", jpeg);
    var values = ContractReadingSkill.readReply(json, reply).path("lines");
    if (!values.isArray() || values.size() > 1500) return null;
    var lines = new ArrayList<String>();
    for (var item : values) {
      if (!item.isTextual()) return null;
      for (String line : item.asText().lines().toList()) {
        String trimmed = line.strip();
        if (trimmed.length() > 3000 || trimmed.indexOf('\0') >= 0) return null;
        if (!trimmed.isEmpty()) lines.add(trimmed);
      }
    }
    String text = String.join("\n", lines);
    long characters = text.codePoints().filter(Character::isLetterOrDigit).count();
    long localCharacters = localText.codePoints().filter(Character::isLetterOrDigit).count();
    // Keep the local reading when the second transcription appears to have skipped much of the page.
    return characters == 0 || characters * 4 < localCharacters * 3 ? null : text;
  }
}
