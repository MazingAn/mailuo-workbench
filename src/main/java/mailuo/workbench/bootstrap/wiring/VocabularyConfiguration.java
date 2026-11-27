package mailuo.workbench.bootstrap.wiring;

import java.time.Clock;
import java.util.*;
import mailuo.workbench.ai.lexicon.api.Vocabulary.*;
import mailuo.workbench.ai.lexicon.application.VocabularyService;
import mailuo.workbench.ai.lexicon.adapter.out.SqlVocabularyStore;
import mailuo.workbench.ai.lexicon.port.out.VocabularySources;
import mailuo.workbench.platform.persistence.api.RelationalDatabase;
import mailuo.workbench.platform.identity.api.ResourceAccess;
import mailuo.workbench.platform.directory.api.WorkplacePeople;
import mailuo.workbench.business.crm.application.CrmCustomers;
import org.springframework.context.annotation.*;
import org.springframework.beans.factory.annotation.Value;
import tools.jackson.databind.json.JsonMapper;

/** 业务组合只在bootstrap完成，词汇模块不反向读取其他领域仓储。 */
@Configuration(proxyBeanMethods=false)
public class VocabularyConfiguration {
  @Bean(initMethod="initialize") SqlVocabularyStore vocabularyStore(RelationalDatabase db,JsonMapper json){return new SqlVocabularyStore(db,json);}
  @Bean VocabularySources vocabularySources(WorkplacePeople directory,CrmCustomers customers,ResourceAccess access,JsonMapper json,
      @Value("${mailuo.speech.vocabulary-seeds:}")String seedFile){
    final List<Term> seeds;
    try(var input=seedFile.isBlank()?getClass().getResourceAsStream("/speech/vocabulary-seeds.json"):java.nio.file.Files.newInputStream(java.nio.file.Path.of(seedFile))){
      if(input==null)throw new IllegalStateException("缺少语音种子词库");
      seeds=List.of(json.readValue(input,Term[].class));
      if(seeds.stream().anyMatch(t->!t.source().equals("seed")||t.kind()!=Kind.INDUSTRY||t.organizationId()!=null))throw new IllegalArgumentException("种子文件仅允许公共行业术语");
    }catch(java.io.IOException failure){throw new IllegalStateException("无法读取语音种子词库",failure);}
    return actor->{
      var terms=new ArrayList<Term>(seeds);
      for(var person:directory.list(actor))
        terms.add(new Term("employee:"+person.id(),person.name(),List.of(),List.of(),Kind.EMPLOYEE,"directory",person.id(),person.organizationId(),1));
      for(var card:customers.allReadable(actor))if(card.enabled())
        terms.add(new Term("customer:"+card.id(),card.name(),card.aliases(),List.of(),card.type()==mailuo.workbench.business.crm.api.CustomerCard.Type.PERSON?Kind.CUSTOMER_PERSON:Kind.CUSTOMER_COMPANY,"crm",card.id(),card.organizationId(),card.version()));
      return List.copyOf(terms);
    };
  }
  @Bean VocabularyService vocabularyService(VocabularySources sources,SqlVocabularyStore store,ResourceAccess access,Clock clock){return new VocabularyService(sources,store,access,clock);}
}
