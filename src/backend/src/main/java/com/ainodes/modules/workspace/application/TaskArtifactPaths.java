package com.ainodes.modules.workspace.application;

import com.ainodes.modules.scheduling.domain.WorkTask;
import com.ainodes.modules.scheduling.application.TaskContractPolicy;
import java.nio.file.Path;

/** The same relative task path survives transfers to a human or a child node. */
public final class TaskArtifactPaths {
    private static final TaskContractPolicy POLICY=new TaskContractPolicy();
    private TaskArtifactPaths() {}
    public static String prefix(WorkTask task) {
        if(!POLICY.managed(task))return "";
        if(!task.getId().matches("[A-Za-z0-9_-]{1,100}"))throw new IllegalArgumentException("无效任务标识");
        return "tasks/"+task.getId()+"/r"+task.getInstructionRevision()+"/";
    }
    public static String resolve(WorkTask task,String name) {
        String prefix=prefix(task);
        if(prefix.isEmpty())return name;
        if(name==null || name.isBlank() || name.contains("\\"))throw new IllegalArgumentException("无效任务文件名");
        Path path=Path.of(name);
        if(path.isAbsolute() || java.util.Arrays.asList(name.split("/")).contains(".."))throw new IllegalArgumentException("任务文件路径越界");
        String safe=path.normalize().toString();
        if(safe.equals(".") || safe.startsWith(".") || safe.isBlank())throw new IllegalArgumentException("无效任务文件名");
        if(safe.startsWith("tasks/")) {
            if(!safe.startsWith(prefix))throw new IllegalArgumentException("不能使用其他任务或旧修订的文件；请显式指定输入版本");
            return safe;
        }
        return prefix+safe;
    }
    public static boolean belongs(WorkTask task,String name) { return prefix(task).isEmpty() || name.startsWith(prefix(task)); }
}
