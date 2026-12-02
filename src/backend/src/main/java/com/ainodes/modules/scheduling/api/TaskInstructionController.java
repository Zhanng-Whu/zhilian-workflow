package com.ainodes.modules.scheduling.api;
import com.ainodes.modules.scheduling.application.*;
import com.ainodes.modules.scheduling.infrastructure.persistence.WorkTaskRepository;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import java.util.Map;

@RestController
@RequestMapping("/api/runtime/tasks")
public class TaskInstructionController {
    private final WorkTaskRepository tasks;private final TaskInstructionService instructions;private final TaskRevisionService revisions;
    public TaskInstructionController(WorkTaskRepository tasks,TaskInstructionService instructions,TaskRevisionService revisions){this.tasks=tasks;this.instructions=instructions;this.revisions=revisions;}
    @GetMapping("/{id}/instructions")
    public Map<String,Object> read(@PathVariable String id){return instructions.view(tasks.findById(id).orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND,"任务不存在或无权访问")));}
    @PutMapping("/{id}/instructions")
    public Map<String,Object> revise(@PathVariable String id,@RequestBody TaskRevisionService.RevisionRequest body){return revisions.revise(id,body);}
}
