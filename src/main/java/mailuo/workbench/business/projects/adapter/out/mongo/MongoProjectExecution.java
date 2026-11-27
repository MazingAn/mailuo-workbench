package mailuo.workbench.business.projects.adapter.out.mongo;
import static com.mongodb.client.model.Filters.*;
import com.mongodb.client.*;
import com.mongodb.*;
import java.util.Optional;
import mailuo.workbench.business.projects.api.ProjectExecution.Plan;
import mailuo.workbench.business.projects.port.out.ProjectExecutionStore;
import mailuo.workbench.platform.directory.api.DirectoryReferenceGuard;
import org.bson.Document;
import tools.jackson.databind.json.JsonMapper;
public final class MongoProjectExecution implements ProjectExecutionStore,DirectoryReferenceGuard {
  private final MongoCollection<Document> rows;private final JsonMapper json;
  public MongoProjectExecution(MongoDatabase db,JsonMapper json){this.json=json;rows=db.getCollection("project_execution").withReadPreference(ReadPreference.primary()).withWriteConcern(WriteConcern.MAJORITY);}
  public Optional<Plan> find(String id){return Optional.ofNullable(rows.find(eq("_id",id)).first()).map(row->json.readValue(row.getString("data"),Plan.class));}
  public boolean save(Plan plan,long expected){
    var row=new Document("_id",plan.projectId()).append("version",plan.version()).append("people",plan.steps().stream().map(s->s.ownerId()).distinct().toList()).append("updatedBy",plan.updatedBy()).append("data",json.writeValueAsString(plan));
    if(expected>0)return rows.replaceOne(and(eq("_id",plan.projectId()),eq("version",expected)),row).getMatchedCount()==1;
    try{rows.insertOne(row);return true;}catch(MongoWriteException duplicate){if(duplicate.getError().getCode()==11000)return false;throw duplicate;}
  }
  public void checkPersonDeletion(String id){if(rows.countDocuments(or(eq("people",id),eq("updatedBy",id)))>0)throw new IllegalStateException("人员仍被项目执行记录引用");}
  public void checkOrganizationDeletion(String id){}
}
