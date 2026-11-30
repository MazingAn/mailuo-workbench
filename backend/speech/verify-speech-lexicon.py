"""隔离Maven输出与PostgreSQL schema；生成Java→Rust同步协议样本，不写正式业务数据。"""
from pathlib import Path
import os
import sys
import subprocess
import tempfile
import uuid
import xml.etree.ElementTree as ET
sys.stdout.reconfigure(encoding="utf-8", errors="replace")

root = Path(__file__).resolve().parents[2]
folder = Path(tempfile.mkdtemp(prefix="mailuo-lexicon-qa-"))
ns = "http://maven.apache.org/POM/4.0.0"
ET.register_namespace("", ns)
pom = ET.parse(root / "backend/pom.xml")
build = pom.getroot().find(f"{{{ns}}}build")
if build is None: build = ET.SubElement(pom.getroot(), f"{{{ns}}}build")
for name, value in {"sourceDirectory": root / "backend/src/main/java", "testSourceDirectory": root / "backend/src/test/java", "directory": folder / "target"}.items():
    ET.SubElement(build, f"{{{ns}}}{name}").text = str(value)
resources = ET.SubElement(build, f"{{{ns}}}resources")
ET.SubElement(ET.SubElement(resources, f"{{{ns}}}resource"), f"{{{ns}}}directory").text = str(root / "backend/src/main/resources")
pom.write(folder / "pom.xml", encoding="utf-8", xml_declaration=True)
cmd = [str(root / "dev/mvn.cmd"), "-q", "-f", str(folder / "pom.xml"), "-Dtest=VocabularyTests,ArchitectureBoundaryTests", f"-Dmailuo.sourceRoot={root / 'backend/src/main/java'}", "test", "dependency:build-classpath", f"-Dmdep.outputFile={folder / 'classpath.txt'}"]
with (folder / "maven.log").open("w", encoding="utf-8") as log:
    subprocess.run(cmd, cwd=root, stdout=log, stderr=log, check=True)
env = os.environ.copy()
props = {line.split("=", 1)[0].strip(): line.split("=", 1)[1].strip() for line in (root / "backend/src/main/resources/application.properties").read_text(encoding="utf-8-sig").splitlines() if "=" in line and not line.lstrip().startswith("#")}
for prop, key in [("mailuo.sql.url", "MAILUO_SQL_URL"), ("mailuo.sql.username", "MAILUO_SQL_USERNAME"), ("mailuo.sql.password", "MAILUO_SQL_PASSWORD")]:
    if not env.get(key): env[key] = props[prop]
env["MAILUO_LEXICON_QA_SCHEMA"] = "qa_lexicon_" + uuid.uuid4().hex
destination = root / "acceptance/语音词汇/2026-11-26/协议样本"
destination.mkdir(parents=True, exist_ok=True)
source = r'''
import java.sql.*;import java.nio.file.*;import java.time.*;import java.util.*;import java.util.concurrent.atomic.AtomicReference;
import mailuo.workbench.ai.lexicon.api.Vocabulary.*;import mailuo.workbench.ai.lexicon.application.VocabularyService;import mailuo.workbench.ai.lexicon.adapter.out.SqlVocabularyStore;
import mailuo.workbench.platform.persistence.api.RelationalDatabase;import mailuo.workbench.platform.identity.api.*;import tools.jackson.databind.json.JsonMapper;
class VocabularySqlCheck {
 static Term employee(String name){return new Term("employee:qa",name,List.of(),List.of(),Kind.EMPLOYEE,"directory","qa","sales",1);}
 public static void main(String[] args)throws Exception {
  String schema=System.getenv("MAILUO_LEXICON_QA_SCHEMA"),url=System.getenv("MAILUO_SQL_URL"),user=System.getenv("MAILUO_SQL_USERNAME"),pass=System.getenv("MAILUO_SQL_PASSWORD");
  if(schema==null||!schema.matches("qa_lexicon_[a-f0-9]{32}"))throw new IllegalStateException("拒绝非隔离schema");
  try(var c=DriverManager.getConnection(url,user,pass);var s=c.createStatement()){s.execute("create schema "+schema);}
  try {
   var json=JsonMapper.builder().build();var db=new RelationalDatabase(url+(url.contains("?")?"&":"?")+"currentSchema="+schema,user,pass);var store=new SqlVocabularyStore(db,json);store.initialize();
   var company=new Term("customer:qa","示例学院",List.of("西飞院"),List.of(),Kind.CUSTOMER_COMPANY,"crm","qa","sales",1);
   var source=new AtomicReference<List<Term>>(List.of(employee("王晨"),company));
   ResourceAccess access=new ResourceAccess(){public boolean permits(Actor a,String p,String o,String id){return a.superAdmin();}public void require(Actor a,String p,String o,String id){if(!permits(a,p,o,id))throw new AccessDenied();}};
   var clock=Clock.fixed(Instant.parse("2026-11-26T00:00:00Z"),ZoneOffset.UTC);var service=new VocabularyService(a->source.get(),store,access,clock);var admin=new Actor("qa-admin",true);
   var enterprise=new Term("enterprise:retention","质保金",List.of(),List.of(),Kind.INDUSTRY,"enterprise",null,null,0);service.edit(admin,enterprise,0);service.publish(admin,enterprise.id(),1,true);
   var full=service.sync(admin,null);if(full.upserts().size()!=3||!full.reset())throw new AssertionError("完整词包错误");
   Files.writeString(Path.of(args[0],"full.json"),json.writeValueAsString(full));
   if(!service.sync(admin,full.cursor()).cursor().equals(full.cursor()))throw new AssertionError("未变更词包未复用游标");
   source.set(List.of(employee("王宸")));var delta=service.sync(admin,full.cursor());if(delta.reset()||!delta.deletions().equals(List.of("customer:qa")))throw new AssertionError("改名删除差量错误");
   Files.writeString(Path.of(args[0],"delta.json"),json.writeValueAsString(delta));
   service.publish(admin,enterprise.id(),2,false);source.set(List.of());var revoked=service.sync(new Actor("qa-admin",false),delta.cursor());
   if(!revoked.reset()||!revoked.upserts().isEmpty())throw new AssertionError("撤权未清理投影");Files.writeString(Path.of(args[0],"revoked.json"),json.writeValueAsString(revoked));
   if(!store.snapshot(full.cursor(),"another",clock.instant()).isEmpty())throw new AssertionError("游标跨账号泄露");
   System.out.println("真实PostgreSQL：建表、发布、乐观锁、同步、改名、删除、停用、撤权、游标账号隔离通过；协议样本已输出");
  } finally {try(var c=DriverManager.getConnection(url,user,pass);var s=c.createStatement()){s.execute("drop schema "+schema+" cascade");}System.out.println("隔离schema已清理");}
 }
}
'''
helper = folder / "VocabularySqlCheck.java"
helper.write_text(source, encoding="utf-8")
cp = str(folder / "target/classes") + os.pathsep + (folder / "classpath.txt").read_text(encoding="utf-8").strip()
result = subprocess.run([str(root / "dev/tools/jdk/bin/java.exe"), "-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8", "--class-path", cp, str(helper), str(destination)], env=env, cwd=root, capture_output=True, text=True, encoding="utf-8", errors="replace")
(folder / "sql.log").write_text(result.stdout + result.stderr, encoding="utf-8")
print(result.stdout)
print("隔离测试目录：", folder)
if result.returncode: raise RuntimeError("词库SQL检查失败，详见隔离目录sql.log")
