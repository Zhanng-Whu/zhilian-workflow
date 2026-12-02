package com.ainodes.modules.scheduling.application;

import com.ainodes.modules.scheduling.domain.*;
import com.ainodes.modules.scheduling.infrastructure.persistence.*;
import com.ainodes.modules.collaboration.domain.Message;
import com.ainodes.modules.workspace.application.WorkspaceService;
import com.ainodes.modules.workspace.infrastructure.persistence.ArtifactRepository;
import com.ainodes.platform.tenancy.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.function.Function;

@Service
public class TaskInstructionService {
    private final WorkTaskRepository tasks;
    private final TaskRevisionRepository revisions;
    private final ArtifactRepository artifacts;
    private final WorkspaceService workspace;
    private final WorkspaceFiles files;
    private final WorkspaceQuotaService quota;
    private final TaskContractPolicy policy;
    private final ObjectMapper json;
    public TaskInstructionService(WorkTaskRepository tasks,TaskRevisionRepository revisions,ArtifactRepository artifacts,
            WorkspaceService workspace,WorkspaceFiles files,WorkspaceQuotaService quota,TaskContractPolicy policy,ObjectMapper json){
        this.tasks=tasks;this.revisions=revisions;this.artifacts=artifacts;this.workspace=workspace;this.files=files;this.quota=quota;this.policy=policy;this.json=json;
    }
    public static final class StaleRevision extends RuntimeException {
        public StaleRevision(){super("任务要求已修订或已停止，本轮旧版本不能继续操作");}
    }
    public TaskContractPolicy policy(){return policy;}
    public String encode(Object value){try{return json.writeValueAsString(value);}catch(Exception e){throw new IllegalArgumentException("任务约定无法序列化",e);}}

    /** Validate and materialize explicit inputs once; mutable node filenames never stand in for a pinned version. */
    public void configure(WorkTask task,String raw,TaskContractPolicy.Options options,int revision){
        Map<String,Object> contract=policy.compile(raw,options,revision);
        List<Map<String,Object>> previousInputs=inputs(task);
        List<Map<String,Object>> pinned=new ArrayList<>();
        if(options!=null && options.inputs()!=null){
            if(options.inputs().size()>16)throw new IllegalArgumentException("每次最多指定 16 份输入");
            for(var requested:options.inputs()){
                if(requested==null || requested.artifactId()==null || requested.version()<1)throw new IllegalArgumentException("输入必须包含文件标识与有效版本");
                var previous=previousInputs.stream().filter(i->requested.artifactId().equals(i.get("artifactId")) && requested.version()==((Number)i.get("version")).intValue()).findFirst().orElse(null);
                if(previous!=null) {
                    byte[] bytes=inputBytes(task,previous);String ref=UUID.randomUUID().toString();
                    Path destination=inputPath(task.getId(),revision,ref);writePinned(destination,bytes);
                    Map<String,Object> reused=new LinkedHashMap<>(previous);reused.put("ref",ref);pinned.add(reused);continue;
                }
                var artifact=artifacts.findById(requested.artifactId()).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND,"输入文件不存在或无权访问"));
                if(!Objects.equals(artifact.getNodeId(),task.getOriginNodeId())&&!Objects.equals(artifact.getNodeId(),task.getCoordinatorNodeId()))throw new ResponseStatusException(HttpStatus.FORBIDDEN,"输入必须来自任务发起节点或执行节点");
                if(requested.version()>artifact.getVersion())throw new ResponseStatusException(HttpStatus.CONFLICT,"指定的输入版本不存在");
                if(!artifact.getFileName().matches("(?i).*\\.(txt|md|json|csv|yaml|yml|xml|html|log)$"))throw new IllegalArgumentException("本批固定输入支持文本资料，二进制资料版本读取尚未开放");
                try(var lease=quota.storageWrite(files.spaceDirectory(),artifact.getFileSize())) {
                    byte[] bytes=workspace.readVersion(artifact,requested.version());
                    String hash=hash(bytes);
                    if(requested.version()==artifact.getVersion() && !hash.equals(artifact.getContentHash()))throw new ResponseStatusException(HttpStatus.CONFLICT,"输入正在变化，请重试");
                    String ref=UUID.randomUUID().toString();String name="input_"+(pinned.size()+1)+"_"+Path.of(artifact.getFileName()).getFileName();
                    writePinned(inputPath(task.getId(),revision,ref),bytes);
                    pinned.add(Map.of("ref",ref,"fileName",name,"sourceFileName",artifact.getFileName(),"artifactId",artifact.getId(),"sourceNodeId",artifact.getNodeId(),"version",requested.version(),"sha256",hash,"bytes",bytes.length));
                }
            }
        }
        if(Boolean.TRUE.equals(contract.get("onlyPinnedInputs")) && pinned.isEmpty())throw new IllegalArgumentException("仅使用指定资料的任务必须选择输入文件及版本");
        contract.put("inputs",pinned);task.setInstructionRevision(revision);task.setContractJson(encode(contract));
    }
    private void writePinned(Path destination,byte[] bytes) {
        try(var lease=quota.storageWrite(files.spaceDirectory(),bytes.length)) {
            Files.createDirectories(destination.getParent());Files.write(destination,bytes,StandardOpenOption.CREATE_NEW);
            if(org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive())
                org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(new org.springframework.transaction.support.TransactionSynchronization(){
                    @Override public void afterCompletion(int status){
                        if(status!=STATUS_COMMITTED)try{Files.deleteIfExists(destination);}catch(java.io.IOException ignored){}
                    }
                });
        }catch(java.io.IOException e){throw new IllegalStateException("无法固定输入版本",e);}
    }
    public void recordRevision(WorkTask task,String reason){
        TaskRevision revision=new TaskRevision();revision.setId(UUID.randomUUID().toString());revision.setTaskId(task.getId());revision.setRevision(task.getInstructionRevision());
        revision.setActorAccountId(WorkspaceContext.accountId());revision.setContractJson(task.getContractJson());revision.setChangeReason(reason);revisions.save(revision);
    }
    /** The row lock linearizes a single tool action with revise/stop/approve; it never spans a model inference. */
    @Transactional
    public <T> T action(WorkTask task,int expectedRevision,Function<WorkTask,T> operation){
        if(task==null)return operation.apply(null);
        WorkTask current=tasks.lockById(task.getId()).orElseThrow(StaleRevision::new);
        if(current.getStatus().isTerminal() || current.getInstructionRevision()!=expectedRevision)throw new StaleRevision();
        return operation.apply(current);
    }
    @Transactional(readOnly=true)
    public boolean current(String taskId,int revision){return tasks.findById(taskId).map(t->!t.getStatus().isTerminal()&&t.getInstructionRevision()==revision).orElse(false);}
    public List<Map<String,Object>> inputs(WorkTask task){
        Object value=policy.read(task).get("inputs");if(!(value instanceof List<?> list))return List.of();
        return list.stream().filter(Map.class::isInstance).map(v->(Map<String,Object>)v).toList();
    }
    public String readInput(WorkTask task,String fileName){
        var ref=inputs(task).stream().filter(i->fileName.equals(i.get("fileName"))||fileName.equals(i.get("ref"))).findFirst().orElse(null);
        if(ref==null)return null;
        return new String(inputBytes(task,ref),StandardCharsets.UTF_8);
    }
    public byte[] inputBytes(WorkTask task,Map<String,Object> input){
        try{
            byte[] bytes=Files.readAllBytes(inputPath(task.getId(),task.getInstructionRevision(),String.valueOf(input.get("ref"))));
            if(!hash(bytes).equals(input.get("sha256")))throw new ResponseStatusException(HttpStatus.CONFLICT,"已固定的输入校验失败，停止使用该资料");
            return bytes;
        }catch(java.io.IOException e){throw new ResponseStatusException(HttpStatus.CONFLICT,"固定输入不可用",e);}
    }
    private Path inputPath(String taskId,int revision,String ref){
        if(!taskId.matches("[A-Za-z0-9_-]{1,100}")||!ref.matches("[A-Za-z0-9_-]{1,100}")||revision<1)throw new IllegalArgumentException("无效输入标识");
        Path p=files.spaceDirectory().resolve(".task-inputs").resolve(taskId).resolve("r"+revision).resolve(ref);files.rejectSymlinks(p);return p;
    }
    public List<Map<String,Object>> manifest(String nodeId,List<String> names){
        List<Map<String,Object>> result=new ArrayList<>();
        for(String name:names){var a=artifacts.findByNodeIdAndFileName(nodeId,name).orElseThrow(()->new IllegalArgumentException("交付文件不存在："+name));
            result.add(Map.of("nodeId",nodeId,"artifactId",a.getId(),"fileName",name,"version",a.getVersion(),"sha256",hash(workspace.readArtifactBytes(nodeId,name))));}
        return result;
    }
    public void bindArtifacts(Message message,List<String> names){message.setArtifactManifestJson(encode(manifest(message.getToNodeId(),names)));}
    public void verifyArtifacts(Message message){
        try(var lease=quota.storageWrite(files.spaceDirectory(),0)){
            if(message.getArtifactManifestJson()==null){if(message.getInstructionRevision()>0&&message.getAttachments()!=null&&!message.getAttachments().equals("[]"))throw new IllegalArgumentException("缺少版本收据");return;}
            List<Map<String,Object>> manifest=json.readValue(message.getArtifactManifestJson(),new com.fasterxml.jackson.core.type.TypeReference<>(){});
            for(var item:manifest){var a=artifacts.findById(String.valueOf(item.get("artifactId"))).orElseThrow();
                if(!Objects.equals(a.getNodeId(),message.getToNodeId()) || a.getVersion()!=((Number)item.get("version")).intValue() || !hash(workspace.readArtifactBytes(a.getNodeId(),a.getFileName())).equals(item.get("sha256")))throw new IllegalArgumentException("文件已变更");}
        }catch(Exception e){throw new ResponseStatusException(HttpStatus.CONFLICT,"审批或交付文件已变化，请按当前版本重新提交");}
    }
    public void validateFiles(WorkTask task,List<String> names){
        if(!policy.managed(task))return;
        var contract=policy.read(task);String kind=String.valueOf(contract.get("deliveryKind"));
        if(!kind.equals("FILE")){if(!names.isEmpty())throw new IllegalArgumentException("当前任务要求无附件交付");return;}
        if(names.isEmpty())throw new IllegalArgumentException("文件任务必须交付实际文件");
        String format=String.valueOf(contract.get("format")).toLowerCase(Locale.ROOT);
        if(!format.equals("any")&&names.stream().anyMatch(n->!n.toLowerCase(Locale.ROOT).endsWith("."+format)))throw new IllegalArgumentException("交付文件格式必须为 "+format);
    }
    public Map<String,Object> view(WorkTask task){
        return Map.of("task",task,"contract",policy.read(task),"legacy",!policy.managed(task),"revisions",revisions.findByTaskIdOrderByRevisionDesc(task.getId()));
    }
    private static String hash(byte[] bytes){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}catch(Exception e){throw new IllegalStateException(e);}}
}
