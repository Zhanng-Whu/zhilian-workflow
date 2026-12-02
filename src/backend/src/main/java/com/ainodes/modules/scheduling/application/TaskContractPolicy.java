package com.ainodes.modules.scheduling.application;

import com.ainodes.modules.scheduling.domain.WorkTask;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;
import java.util.*;
import java.util.regex.Pattern;

/** Only authenticated task instructions/options enter this parser. Files, memory and model output never do. */
@Component
public class TaskContractPolicy {
    private final ObjectMapper json = new ObjectMapper();
    public record Options(Boolean allowFileWrites, Boolean allowDelegation, Boolean allowCommands,
                          Boolean allowNetworkReads, Boolean allowExternalWrites, Boolean onlyPinnedInputs,
                          String deliveryKind, String format, Integer exactItemCount,
                          List<Input> inputs) {}
    public record Input(String artifactId, int version) {}
    public static final Set<String> FILE_TOOLS = Set.of("write_file", "download_image", "remember_note");
    public static final Set<String> DELEGATION_TOOLS = Set.of("task_assign", "question_ask", "send_message", "info_send", "task_send");
    public static final Set<String> NETWORK_TOOLS = Set.of("web_fetch", "web_search", "download_image", "xhs_search_notes", "xhs_get_note", "xhs_list_my_notes", "xhs_list_comments", "xhs_publication_status");
    public static final Set<String> EXTERNAL_TOOLS = Set.of("xhs_note_submit_for_review", "xhs_reply_submit_for_review");

    public Map<String,Object> compile(String raw, Options options, int revision) {
        if (raw == null || raw.isBlank() || raw.length() > 20000) throw new IllegalArgumentException("任务指令须为 1–20000 字");
        String text = raw.trim();
        List<Map<String,Object>> sources = new ArrayList<>();
        boolean noFiles = match(text,"(?:不(?:要|得|能)?|禁止|仅禁止|别)(?:再|继续|去|做)?(?:创建|生成|新建|写入|写|修改|改动|改|建|保存|输出)(?:任何|任何新的|新的|新|业务|本地)?(?:文件|文档)|不(?:创建|修改)(?:任何)?文件|do not (?:write|create|modify)(?: any)? files|no file (?:writes|changes)","allowFileWrites",sources);
        boolean noCode = match(text,"(?:不(?:要|得|能)?|禁止)(?:修改|改动|写|编写|生成|改)(?:任何)?代码|do not (?:write|modify) code", "allowCodeWrites", sources);
        boolean noDelegate = match(text,"(?:不(?:要|得|能)?|禁止|别)(?:再|继续)?(?:委派|分派|派单|委托|转交|分配给)|(?:只|仅)(?:由|让).{1,80}?(?:完成|执行)|do not delegate|no delegation", "allowDelegation", sources);
        boolean analysis = match(text,"(?:只|仅)(?:做)?(?:分析|浏览|阅读|给需求|提建议)|(?:不(?:要|得)?|禁止)(?:执行命令|运行命令|执行代码|执行)|analysis only|read.only", "allowCommands", sources);
        boolean noNetwork = match(text,"(?:不(?:要|得)?|禁止)(?:访问|使用|连接)(?:任何)?(?:外部|网络|网站)|(?:不(?:要|得|能)?|禁止)联网|no network", "allowNetworkReads", sources);
        boolean noExternal = match(text,"(?:不(?:要|得)?|禁止)(?:发布|发文|回复|外部写入)|do not publish", "allowExternalWrites", sources);
        boolean pinned = match(text,"(?:只|仅)(?:能|允许)?(?:使用|用|依据|引用).{0,80}?(?:指定|提供|这份|该份|版本|资料)|固定版本|only (?:use|cite).{0,40}?(?:input|version)", "onlyPinnedInputs", sources);
        String format = findFormat(text);
        boolean wantsFile = Pattern.compile("(?:写|创建|生成|保存|交付|输出|返回|修改).{0,60}(?:文件|文档|附件|\\.(?:md|txt|docx|pdf|html|json))|(?:Markdown|Word|TXT|PDF|DOCX).{0,16}(?:文件|格式).{0,16}(?:交付|输出)|(?:交付|输出).{0,16}(?:Markdown|Word|TXT|PDF|DOCX)",Pattern.CASE_INSENSITIVE).matcher(text).find();
        boolean textOnly = Pattern.compile("(?:纯文字|纯文本|无附件|只(?:需|要)?回答|只(?:给|回答|输出|提供).{0,8}(?:点|条)|text only)",Pattern.CASE_INSENSITIVE).matcher(text).find();
        String kind = textOnly || noFiles || !wantsFile ? "TEXT" : "FILE";
        if (options != null && options.deliveryKind()!=null) kind=options.deliveryKind().toUpperCase(Locale.ROOT);
        if (!Set.of("TEXT","FILE","JSON").contains(kind)) throw new IllegalArgumentException("交付形式仅支持 TEXT、FILE、JSON");
        if (options != null && options.format()!=null) format=options.format().toUpperCase(Locale.ROOT);
        if (!Set.of("TEXT","ANY","MD","DOCX","TXT","JSON","PDF","HTML").contains(format)) throw new IllegalArgumentException("不支持的交付格式");
        if (!kind.equals("FILE")) format=kind.equals("JSON") ? "JSON" : "TEXT";
        else if (format.equals("TEXT")) format="ANY";
        boolean files = !noFiles && choose(options == null ? null : options.allowFileWrites(), wantsFile || kind.equals("FILE"));
        if (kind.equals("FILE") && !files) throw new IllegalArgumentException("文件交付与禁止写文件冲突，请修改任务要求或交付形式");
        boolean delegation = !noDelegate && choose(options == null ? null : options.allowDelegation(), Pattern.compile("委派|分派|task_assign|交给.{1,40}(?:节点|AI)|多节点协作",Pattern.CASE_INSENSITIVE).matcher(text).find());
        boolean network = !noNetwork && !pinned && choose(options == null ? null : options.allowNetworkReads(), Pattern.compile("搜索|联网|查阅网页|web_search|web_fetch").matcher(text).find());
        boolean external = !noExternal && choose(options == null ? null : options.allowExternalWrites(), false);
        boolean onlyPinned = pinned || choose(options == null ? null : options.onlyPinnedInputs(), false);
        Integer count = null;
        var countMatch=Pattern.compile("(?:只|仅)(?:需|要)?(?:回答|给出|给|提供|输出)([一二三四五六七八九十0-9]{1,2})(?:点|条|行)").matcher(text);
        if(countMatch.find()){String n=countMatch.group(1);count=n.matches("[0-9]+")?Integer.parseInt(n):"一二三四五六七八九十".indexOf(n)+1;}
        if(options!=null && options.exactItemCount()!=null) {
            if(count!=null && !count.equals(options.exactItemCount()))throw new IllegalArgumentException("条目选项与原文冲突，请先修改完整指令");
            count=options.exactItemCount();
        }
        if(count!=null && (count<1 || count>20))throw new IllegalArgumentException("条目数须在 1–20 之间");
        Map<String,Object> contract=new LinkedHashMap<>();
        contract.put("schemaVersion",1);contract.put("revision",revision);contract.put("originalInstruction",raw);
        contract.put("objective",text);contract.put("inputs",List.of());contract.put("sourceSpans",sources);
        contract.put("mustDo",Arrays.stream(text.split("[。；\\n]" )).filter(s->s.contains("必须")||s.contains("务必")).toList());
        contract.put("constraints",sources.stream().map(s->s.get("text")).toList());
        contract.put("deliveryKind",kind);contract.put("format",format);contract.put("exactItemCount",count);
        contract.put("allowFileWrites",files);contract.put("allowCodeWrites",!noCode);contract.put("allowDelegation",delegation);
        contract.put("allowNetworkReads",network && !onlyPinned);contract.put("allowExternalWrites",external);
        // An unrestricted shell cannot guarantee file/network prohibitions. Fail closed until the runner can enforce them.
        contract.put("allowCommands",false); // Re-enable only when the runner enforces all declared prohibitions.
        contract.put("onlyPinnedInputs",onlyPinned);
        contract.put("deliverables",List.of(kind+":"+format));contract.put("acceptance_criteria",List.of("交付符合当前任务要求", "交付形式及资料版本符合当前任务约定"));
        contract.put("report_policy","ON_BLOCKED_OR_COMPLETED");
        contract.put("interpretation","明确禁止规则与用户选项共同生效；未识别的语义要求保留原文供验收，不由模型自行扩大授权。");
        return contract;
    }
    public Map<String,Object> read(WorkTask task) {
        try {return task==null||task.getContractJson()==null?Map.of():json.readValue(task.getContractJson(),new com.fasterxml.jackson.core.type.TypeReference<>(){});}
        catch(Exception e){throw new IllegalArgumentException("任务约定无法读取",e);}
    }
    public boolean managed(WorkTask task){return read(task).containsKey("schemaVersion");}
    public boolean flag(WorkTask task,String key){return Boolean.TRUE.equals(read(task).get(key));}
    public boolean textDelivery(WorkTask task){return managed(task)&&!"FILE".equals(read(task).get("deliveryKind"));}
    public String denied(WorkTask task,String tool,Map<String,Object> args) {
        if(task==null && !Set.of("reasoning_checkpoint","run_idle","task_status_get").contains(tool))return "请先由真人创建明确任务，不能在无任务约定时操作";
        if(!managed(task))return null; // Explicitly labelled legacy tasks retain their existing contract until revised.
        if(FILE_TOOLS.contains(tool)&&!flag(task,"allowFileWrites"))return "任务禁止创建或修改业务文件/记忆";
        if(DELEGATION_TOOLS.contains(tool)&&!flag(task,"allowDelegation"))return "任务不允许委派或委托其他 AI";
        if(tool.equals("execute_command")&&!flag(task,"allowCommands"))return "当前任务未授权命令执行，或执行器无法保障其文件/网络禁止项";
        if(NETWORK_TOOLS.contains(tool)&&!flag(task,"allowNetworkReads"))return "任务不允许外部资料读取";
        if(EXTERNAL_TOOLS.contains(tool)&&!flag(task,"allowExternalWrites"))return "任务未授权外部写入或发布稿提交";
        if(tool.equals("write_file")&&!flag(task,"allowCodeWrites")&&Objects.toString(args.get("file_name"),"").matches("(?i).*(?:\\.(?:java|py|js|jsx|ts|tsx|sh|bash|sql|c|cpp|go|rs|php|rb)|Dockerfile|Makefile)$"))return "任务禁止修改代码";
        if(!flag(task,"allowFileWrites") && args.get("attach_files") instanceof List<?> a && !a.isEmpty())return "禁止写文件的任务不能自动复制或转换交付附件";
        return null;
    }
    public void validateText(WorkTask task,String text) {
        Map<String,Object> c=read(task);if(!managed(task))return;
        if(text==null||text.isBlank())throw new IllegalArgumentException("文字交付不能为空");
        if(c.get("exactItemCount") instanceof Number n){long count=text.lines().filter(s->!s.isBlank()).count();if(count!=n.intValue())throw new IllegalArgumentException("当前交付要求恰好 "+n+" 条，每条独立一行，不附加标题或说明");}
        if("JSON".equals(c.get("deliveryKind")))try{json.readTree(text);}catch(Exception e){throw new IllegalArgumentException("交付必须是有效 JSON");}
    }
    private static boolean choose(Boolean explicit,boolean fallback){return explicit==null?fallback:explicit;}
    private static boolean match(String text,String expression,String rule,List<Map<String,Object>> sources){var m=Pattern.compile(expression,Pattern.CASE_INSENSITIVE).matcher(text);boolean found=false;while(m.find()){sources.add(Map.of("rule",rule,"text",m.group(),"start",m.start(),"end",m.end()));found=true;}return found;}
    private static String findFormat(String text){
        String s=text.toLowerCase(Locale.ROOT);
        if(s.contains("markdown")||s.contains(".md"))return "MD";
        if(s.contains("word")||s.contains(".docx"))return "DOCX";
        if(s.contains(".txt")||s.contains("txt格式"))return "TXT";
        if(s.contains(".pdf")||s.contains("pdf文件"))return "PDF";
        if(s.contains(".html"))return "HTML";
        return "TEXT";
    }
}
