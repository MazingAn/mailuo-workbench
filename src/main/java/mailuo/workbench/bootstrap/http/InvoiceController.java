package mailuo.workbench.bootstrap.http;

import jakarta.servlet.http.HttpServletRequest;
import java.io.*;
import mailuo.workbench.business.invoices.api.InvoiceFile.*;
import mailuo.workbench.business.invoices.application.Invoices;
import mailuo.workbench.business.invoices.port.out.InvoiceStore;
import mailuo.workbench.bootstrap.ops.WorkstationDirectoryWriter;
import mailuo.workbench.platform.identity.api.*;
import mailuo.workbench.platform.identity.adapter.in.http.BearerSessionToken;
import org.springframework.http.*;
import org.springframework.core.io.InputStreamResource;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.json.JsonMapper;

@RestController
@RequestMapping("/api/v1/invoices")
public final class InvoiceController {
  private final Invoices invoices;private final Identity identity;private final WorkstationDirectoryWriter writer;private final JsonMapper json;
  public InvoiceController(Invoices invoices,Identity identity,WorkstationDirectoryWriter writer,JsonMapper json){this.invoices=invoices;this.identity=identity;this.writer=writer;this.json=json;}
  private Actor actor(HttpServletRequest request){return identity.currentActor(BearerSessionToken.from(request.getHeader("Authorization")));}
  @GetMapping("/context") public Context context(HttpServletRequest request){return invoices.context(actor(request));}
  @PostMapping("/link-preview") public java.util.List<Source> preview(HttpServletRequest request,@RequestBody Links links){return invoices.previewLinks(actor(request),links);}
  @GetMapping public Page list(HttpServletRequest request,@RequestParam(defaultValue="")String q,@RequestParam(required=false)String customerId,@RequestParam(required=false)String contractId,@RequestParam(required=false)String projectId,@RequestParam(required=false)Status status,@RequestParam(defaultValue="0")int offset,@RequestParam(defaultValue="20")int limit){return invoices.list(actor(request),new InvoiceStore.Filter(q,customerId,contractId,projectId,status),offset,limit);}
  @GetMapping("/{id}") public View read(HttpServletRequest request,@PathVariable String id){return invoices.view(actor(request),id);}
  @PutMapping("/{id}") public View save(HttpServletRequest request,@PathVariable String id,@RequestBody Save input){return writer.call(()->invoices.save(actor(request),id,input));}
  @PostMapping("/{id}/void") public View voidInvoice(HttpServletRequest request,@PathVariable String id,@RequestBody VoidInput input){return writer.call(()->invoices.voidInvoice(actor(request),id,input));}
  public record Upload(long version,String filename){}
  @PostMapping(path="/{id}/attachments",consumes=MediaType.APPLICATION_OCTET_STREAM_VALUE)
  public View upload(HttpServletRequest request,@PathVariable String id)throws IOException{
    actor(request);var stream=new DataInputStream(request.getInputStream());
    final int length;
    try{length=stream.readInt();}catch(EOFException truncated){throw new IllegalArgumentException("发票附件信息不完整，请重新选择文件");}
    if(length<1||length>16000)throw new IllegalArgumentException("发票附件信息无效");
    var metadata=stream.readNBytes(length);
    if(metadata.length!=length)throw new IllegalArgumentException("发票附件信息不完整，请重新选择文件");
    final Upload input;
    try{input=json.readValue(metadata,Upload.class);}catch(tools.jackson.core.JacksonException invalid){throw new IllegalArgumentException("发票附件信息无效，请重新选择文件");}
    if(input==null||input.version()<1||input.filename()==null||input.filename().isBlank())throw new IllegalArgumentException("请先保存发票草稿，再选择有效附件");
    var bytes=stream.readNBytes(20*1024*1024+1);
    return writer.call(()->{try{return invoices.upload(actor(request),id,input.version(),input.filename(),new ByteArrayInputStream(bytes));}catch(IOException failure){throw new UncheckedIOException(failure);}});
  }
  @GetMapping("/{id}/attachments/{attachmentId}")
  public ResponseEntity<InputStreamResource> original(HttpServletRequest request,@PathVariable String id,@PathVariable String attachmentId)throws IOException{
    var actor=actor(request);var view=invoices.view(actor,id);var attachment=view.invoice().attachments().stream().filter(a->a.id().equals(attachmentId)).findFirst().orElseThrow(()->new IllegalArgumentException("附件不存在"));
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_OCTET_STREAM).header(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.attachment().filename(attachment.filename(),java.nio.charset.StandardCharsets.UTF_8).build().toString()).body(new InputStreamResource(invoices.original(actor,id,attachmentId)));
  }
}
