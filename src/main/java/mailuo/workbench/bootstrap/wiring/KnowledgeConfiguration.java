package mailuo.workbench.bootstrap.wiring;

import com.mongodb.client.MongoDatabase;
import java.time.Clock;
import mailuo.workbench.business.knowledge.adapter.out.mongo.MongoKnowledge;
import mailuo.workbench.business.knowledge.adapter.out.mongo.MongoProjectMaterials;
import mailuo.workbench.business.knowledge.application.ProjectMaterialsService;
import mailuo.workbench.platform.evidence.api.OriginalFiles;
import mailuo.workbench.ai.conversation.api.ConversationAttachments;
import mailuo.workbench.business.knowledge.application.ProjectKnowledge;
import mailuo.workbench.business.knowledge.api.KnowledgeFile.Section;
import mailuo.workbench.business.knowledge.port.out.*;
import mailuo.workbench.business.projects.api.ProjectReferences;
import mailuo.workbench.platform.identity.api.ResourceAccess;
import org.springframework.context.annotation.*;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
public class KnowledgeConfiguration {
  @Bean MongoKnowledge knowledgeStore(MongoDatabase db, JsonMapper json) { return new MongoKnowledge(db, json); }
  @Bean MongoProjectMaterials projectMaterialsStore(MongoDatabase db,JsonMapper json){return new MongoProjectMaterials(db,json);}
  @Bean ProjectMaterialText projectMaterialText(ConversationAttachments reader){return (name,bytes)->{
    try{var result=reader.read(name,bytes);return new ProjectMaterialText.Extracted(result.text(),result.truncated()?"已提取文字节选，原件完整保留":null);}
    catch(IllegalArgumentException unavailable){return new ProjectMaterialText.Extracted("","未提取正文，使用人工摘要："+unavailable.getMessage());}
  };}
  @Bean ProjectMaterialsService projectMaterialsService(ProjectKnowledge knowledge,KnowledgeProjects projects,ProjectMaterialsStore store,OriginalFiles originals,ProjectMaterialText text,ResourceAccess access,Clock clock){return new ProjectMaterialsService(knowledge,projects,store,originals,text,access,clock);}
  @Bean KnowledgeProjects knowledgeProjects(ProjectReferences projects) {
    return (actor, id) -> {
      var project = projects.requireReadableScope(actor, id);
      return new KnowledgeProjects.Scope(project.id(), project.organizationId(), project.ownerId(),
          project.template().id(), project.template().version(), project.template().knowledgeSections().stream()
              .map(s -> new Section(s.code(), s.name(), s.guidance())).toList());
    };
  }
  @Bean ProjectKnowledge projectKnowledge(KnowledgeProjects projects, KnowledgeStore store, ResourceAccess access, Clock clock) {
    return new ProjectKnowledge(projects, store, access, clock);
  }
}
