package mailuo.workbench.bootstrap.wiring;

import com.mongodb.client.MongoDatabase;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import mailuo.workbench.business.knowledge.adapter.out.mongo.MongoKnowledge;
import mailuo.workbench.business.knowledge.adapter.out.mongo.MongoProjectMaterials;
import mailuo.workbench.business.knowledge.application.ProjectMaterialsService;
import mailuo.workbench.business.knowledge.application.ProjectKnowledgeAccess;
import mailuo.workbench.platform.evidence.api.OriginalFiles;
import mailuo.workbench.ai.conversation.api.ConversationAttachments;
import mailuo.workbench.business.knowledge.application.ProjectKnowledge;
import mailuo.workbench.business.knowledge.api.KnowledgeFile.Section;
import mailuo.workbench.business.knowledge.api.KnowledgeFile.SourceContract;
import mailuo.workbench.business.knowledge.port.out.*;
import mailuo.workbench.business.projects.application.Projects;
import mailuo.workbench.business.projects.api.ProjectReferences;
import mailuo.workbench.platform.identity.api.ResourceAccess;
import mailuo.workbench.platform.identity.api.SharedBusinessReader;
import mailuo.workbench.platform.identity.api.ContentLabelPolicy;
import mailuo.workbench.platform.identity.api.Actor;
import mailuo.workbench.platform.identity.api.AccessDenied;
import org.springframework.context.annotation.*;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
public class KnowledgeConfiguration {
  @Bean MongoKnowledge knowledgeStore(MongoDatabase db, JsonMapper json) { return new MongoKnowledge(db, json); }
  @Bean MongoProjectMaterials projectMaterialsStore(MongoDatabase db,JsonMapper json){return new MongoProjectMaterials(db,json);}
  @Bean ProjectMaterialText projectMaterialText(ConversationAttachments reader,
      mailuo.workbench.business.contracts.adapter.out.document.ContractScanOcr ocr) {
    return new mailuo.workbench.business.knowledge.adapter.out.document.ProjectSourceReader((name,bytes)->{
      var result = reader.read(name,bytes);
      return new ProjectMaterialText.Extracted(result.text(),result.truncated() ? "正文仅提取节选，请核对完整原件" : null);
    },ocr::readPage);
  }
  @Bean ProjectKnowledgeAccess projectKnowledgeAccess(ResourceAccess permissions, SharedBusinessReader employees, ContentLabelPolicy labels) {
    return new ProjectKnowledgeAccess(permissions, employees, labels);
  }
  @Bean ProjectMaterialsService projectMaterialsService(ProjectKnowledge knowledge,KnowledgeProjects projects,ProjectMaterialsStore store,OriginalFiles originals,ProjectMaterialText text,ProjectKnowledgeAccess access,Clock clock){return new ProjectMaterialsService(knowledge,projects,store,originals,text,access,clock);}
  @Bean KnowledgeProjects knowledgeProjects(Projects projects) {
    return new KnowledgeProjects() {
      public Scope requireReadable(Actor actor, String id) {
        var project = projects.requireReadableScope(actor, id);
        return new Scope(project.id(), project.organizationId(), project.ownerId(),
            project.template().id(), project.template().version(), project.template().knowledgeSections().stream()
                .map(s -> new Section(s.code(), s.name(), s.guidance())).toList());
      }
      public List<LinkedProject> confirmedForContract(Actor actor, String id) {
        return projects.confirmedForContract(actor, id).stream()
            .map(project -> new LinkedProject(project.id(), project.name(), project.organizationId(), project.ownerId())).toList();
      }
      public Optional<SourceContract> confirmedContract(Actor actor, String project, String contract) {
        try {
          return projects.confirmedContract(actor, project, contract)
              .map(verified -> new SourceContract(verified.id(), verified.number(), verified.title()));
        } catch (ProjectReferences.Missing unavailable) { throw new AccessDenied(); }
      }
    };
  }
  @Bean ProjectKnowledge projectKnowledge(KnowledgeProjects projects, KnowledgeStore store, ProjectKnowledgeAccess access, Clock clock) {
    return new ProjectKnowledge(projects, store, access, clock);
  }
}
