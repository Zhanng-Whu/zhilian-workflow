package com.ainodes.modules.scheduling.application;

import com.ainodes.modules.scheduling.domain.WorkTask;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class TaskContractPolicyTest {
    final TaskContractPolicy policy=new TaskContractPolicy();
    WorkTask task(String raw) throws Exception {var t=new WorkTask();t.setContractJson(new ObjectMapper().writeValueAsString(policy.compile(raw,null,1)));return t;}
    @Test void explicitProhibitionsDenyWritesCommandsDelegationAndAttachmentCopies() throws Exception {
        var t=task("不改文件、不委派、只回答三点。分析当前方案。");
        for(String tool:List.of("write_file","download_image","remember_note","execute_command","task_assign","task_send","question_ask"))assertNotNull(policy.denied(t,tool,Map.of()),tool);
        assertNotNull(policy.denied(t,"human_report",Map.of("attach_files",List.of("old.txt"))));
        assertNull(policy.denied(t,"human_report",Map.of()));
        policy.validateText(t,"1. 第一项\n2. 第二项\n3. 第三项");
        assertThrows(IllegalArgumentException.class,()->policy.validateText(t,"标题\n1. 第一项\n2. 第二项\n3. 第三项"));
    }
    @Test void modelRoleAndSourceTextCannotExpandDefaultPermissions() throws Exception {
        var t=task("解释一下数字员工如何协作");
        assertTrue(policy.textDelivery(t));
        for(String tool:List.of("write_file","task_assign","web_search","xhs_note_submit_for_review"))assertNotNull(policy.denied(t,tool,Map.of()));
    }
    @Test void outputCountConflictMustBeResolvedInTheActualInstruction() {
        var options=new TaskContractPolicy.Options(null,null,null,null,null,null,"TEXT",null,4,null);
        assertThrows(IllegalArgumentException.class,()->policy.compile("只回答三点",options,1));
    }
    @Test void explicitBanCannotBeOverriddenByCheckbox() {
        var options=new TaskContractPolicy.Options(true,true,true,true,true,false,"TEXT",null,null,null);
        var c=policy.compile("不要修改文件，不要委派，不要联网，不要发布。",options,1);
        for(String key:List.of("allowFileWrites","allowDelegation","allowCommands","allowNetworkReads","allowExternalWrites"))assertEquals(false,c.get(key),key);
        assertFalse(((List<?>)c.get("sourceSpans")).isEmpty());
        for(String ban:List.of("不联网", "不得联网", "禁止联网"))
            assertEquals(false,policy.compile(ban,options,1).get("allowNetworkReads"));
    }
    @Test void fileAndCodeAreSeparatePermissions() throws Exception {
        var t=task("不修改代码，写说明.md，交付 Markdown 文件。");
        assertNull(policy.denied(t,"write_file",Map.of("file_name","说明.md")));
        assertNotNull(policy.denied(t,"write_file",Map.of("file_name","main.py")));
        assertEquals("MD",policy.read(t).get("format"));
    }
    @Test void readingAnExistingMarkdownFileDoesNotAuthorizeCreatingFiles() throws Exception {
        var t=task("只分析 source.md，不执行。只回答三点。");
        assertTrue(policy.textDelivery(t));
        assertNotNull(policy.denied(t,"write_file",Map.of("file_name","report.md")));
    }
    @Test void originalInstructionIsNotTruncatedToASummary() {
        String raw="背景".repeat(1800)+"。不改文件，不委派，只回答三点。";
        var c=policy.compile(raw,null,1);
        assertEquals(raw,c.get("originalInstruction"));assertEquals(false,c.get("allowDelegation"));assertEquals(3,c.get("exactItemCount"));
    }
    @Test void pinnedInputsExcludeNetworkEvenWhenOptionsTryToEnableIt() {
        var c=policy.compile("仅使用我提供的这份资料",new TaskContractPolicy.Options(null,null,null,true,null,null,null,null,null,null),1);
        assertEquals(true,c.get("onlyPinnedInputs"));assertEquals(false,c.get("allowNetworkReads"));
    }
    @Test void structuredJsonMustActuallyParse() throws Exception {
        var t=new WorkTask();t.setContractJson(new ObjectMapper().writeValueAsString(policy.compile("返回结论",new TaskContractPolicy.Options(null,null,null,null,null,null,"JSON",null,null,null),1)));
        policy.validateText(t,"{\"ok\":true}");assertThrows(IllegalArgumentException.class,()->policy.validateText(t,"```json\n{}\n```"));
    }
}
