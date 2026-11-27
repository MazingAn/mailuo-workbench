package mailuo.workbench.business.knowledge.port.out;
@FunctionalInterface
public interface ProjectMaterialText {
  record Extracted(String text,String note) {}
  Extracted read(String filename,byte[] content);
}
