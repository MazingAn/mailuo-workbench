package mailuo.workbench.bootstrap.http;
import jakarta.servlet.http.HttpServletRequest;
import java.io.*;
import java.util.List;
import mailuo.workbench.business.knowledge.api.ProjectMaterials.*;
import mailuo.workbench.business.knowledge.application.ProjectMaterialsService;
import mailuo.workbench.bootstrap.ops.WorkstationDirectoryWriter;
import mailuo.workbench.platform.identity.api.*;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import org.springframework.http.*;
import org.springframework.core.io.InputStreamResource;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.json.JsonMapper;
@RestController
@RequestMapping("/api/v1/projects/{id}")
public final class ProjectMaterialsController {
  private final ProjectMaterialsService materials;private final Identity identity;private final JsonMapper json;private final WorkstationDirectoryWriter writer;
  public ProjectMaterialsController(ProjectMaterialsService materials,Identity identity,JsonMapper json,WorkstationDirectoryWriter writer){this.materials=materials;this.identity=identity;this.json=json;this.writer=writer;}
  private Actor actor(HttpServletRequest r){return identity.currentActor(BearerSessionToken.from(r.getHeader("Authorization")));}
  @GetMapping("/materials") public List<Document> list(HttpServletRequest r,@PathVariable String id){return materials.list(actor(r),id);}
  @GetMapping("/materials/{documentId}") public Document get(HttpServletRequest r,@PathVariable String id,@PathVariable String documentId){return materials.document(actor(r),id,documentId);}
  @PostMapping(path="/materials",consumes="application/octet-stream") public Document upload(HttpServletRequest r,@PathVariable String id)throws IOException{
    actor(r);var input=new DataInputStream(r.getInputStream());int length=input.readInt();if(length<1||length>16000)throw new IllegalArgumentException("资料信息无效");
    var data=json.readValue(input.readNBytes(length),Upload.class);var bytes=input.readNBytes(20*1024*1024+1);
    return writer.call(()->{try{return materials.upload(actor(r),id,data,new ByteArrayInputStream(bytes));}catch(IOException failure){throw new UncheckedIOException(failure);}});
  }
  @GetMapping("/materials/{documentId}/original") public ResponseEntity<InputStreamResource> original(HttpServletRequest r,@PathVariable String id,@PathVariable String documentId)throws IOException{
    var actor=actor(r);var info=materials.document(actor,id,documentId);
    return ResponseEntity.ok().contentType(MediaType.APPLICATION_OCTET_STREAM).cacheControl(CacheControl.noStore())
      .header(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.attachment().filename(info.filename(),java.nio.charset.StandardCharsets.UTF_8).build().toString())
      .body(new InputStreamResource(materials.original(actor,id,documentId)));
  }
  @GetMapping("/retrospective") public Review review(HttpServletRequest r,@PathVariable String id){return materials.review(actor(r),id);}
  @PutMapping("/retrospective") public Review save(HttpServletRequest r,@PathVariable String id,@RequestBody ReviewInput input){return writer.call(()->materials.saveReview(actor(r),id,input));}
}
