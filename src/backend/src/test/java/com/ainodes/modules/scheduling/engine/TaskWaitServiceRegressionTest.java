package com.ainodes.modules.scheduling.engine;

import com.ainodes.modules.collaboration.domain.*;
import com.ainodes.modules.collaboration.infrastructure.persistence.MessageRepository;
import com.ainodes.modules.scheduling.domain.*;
import com.ainodes.modules.scheduling.infrastructure.persistence.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import java.time.LocalDateTime;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TaskWaitServiceRegressionTest {
    final TaskWaitRepository waits=mock(TaskWaitRepository.class);
    final TaskAssignmentRepository assignments=mock(TaskAssignmentRepository.class);
    final MessageRepository messages=mock(MessageRepository.class);
    final ExecutionOutboxService outbox=mock(ExecutionOutboxService.class);
    final TaskWaitService service=new TaskWaitService(waits,assignments,messages,outbox,new ObjectMapper());
    TaskWait waitFor(String branch,String... children) throws Exception {
        var w=new TaskWait();w.setId("wait-"+branch);w.setTaskId("task");w.setNodeId("worker");w.setAssignmentId(branch);
        w.setStatus(TaskWaitStatus.ACTIVE);w.setWaitForJson(new ObjectMapper().writeValueAsString(children));
        w.setWakeOnJson("[\"ALL_COMPLETED\",\"ANY_BLOCKED\",\"NEW_QUESTION\"]");return w;
    }
    TaskAssignment child(String id,String parent,AssignmentStatus status) {
        var a=new TaskAssignment();a.setId(id);a.setTaskId("task");a.setAssignerNodeId("worker");a.setAssigneeNodeId("specialist");
        a.setParentAssignmentId(parent);a.setStatus(status);when(assignments.findById(id)).thenReturn(Optional.of(a));return a;
    }
    Message result(String assignment) {
        var m=new Message();m.setTaskId("task");m.setToNodeId("worker");m.setAssignmentId(assignment);
        m.setIntent(MessageIntent.RESULT_SUBMISSION);m.setRequiresResponse(true);return m;
    }
    @Test void allCompletedBarrierWaitsForEveryChild() throws Exception {
        var a=child("a","branch",AssignmentStatus.SUBMITTED);var b=child("b","branch",AssignmentStatus.RUNNING);
        var wait=waitFor("branch","a","b");
        when(waits.findByTaskIdAndNodeIdAndStatusOrderByCreatedAtDesc("task","worker",TaskWaitStatus.ACTIVE)).thenReturn(List.of(wait));
        when(assignments.findByTaskIdAndAssignerNodeIdOrderByCreatedAtAsc("task","worker")).thenReturn(List.of(a,b));
        assertFalse(service.shouldEnqueue(result("a")));assertEquals(TaskWaitStatus.ACTIVE,wait.getStatus());
        b.setStatus(AssignmentStatus.SUBMITTED);
        assertTrue(service.shouldEnqueue(result("b")));assertEquals(TaskWaitStatus.WOKEN,wait.getStatus());
    }
    @Test void unrelatedAssignmentDoesNotWakeOrCancelAnotherBranch() throws Exception {
        var wait=waitFor("branch-a");child("child-b","branch-b",AssignmentStatus.SUBMITTED);
        when(waits.findByTaskIdAndNodeIdAndStatusOrderByCreatedAtDesc("task","worker",TaskWaitStatus.ACTIVE)).thenReturn(List.of(wait));
        assertTrue(service.shouldEnqueue(result("child-b")));assertEquals(TaskWaitStatus.ACTIVE,wait.getStatus());
        when(waits.save(any())).thenAnswer(i->i.getArgument(0));
        service.register("task","worker","branch-b",List.of(),List.of("NEW_QUESTION"),null,"等待回答");
        assertEquals(TaskWaitStatus.ACTIVE,wait.getStatus());
    }
    @Test void cannotWaitOnSelfForeignTaskOrSiblingBranch() {
        var wrong=child("wrong","sibling",AssignmentStatus.RUNNING);
        assertThrows(IllegalArgumentException.class,()->service.validate("task","worker","branch",List.of("wrong"),List.of(),null));
        wrong.setParentAssignmentId("branch");wrong.setTaskId("foreign");
        assertThrows(IllegalArgumentException.class,()->service.validate("task","worker","branch",List.of("wrong"),List.of(),null));
    }
    @Test void invalidOrMissingDeadlineDoesNotCancelExistingWait() throws Exception {
        var wait=waitFor("branch");
        when(waits.findByTaskIdAndNodeIdAndStatusOrderByCreatedAtDesc("task","worker",TaskWaitStatus.ACTIVE)).thenReturn(List.of(wait));
        assertThrows(IllegalArgumentException.class,()->service.register("task","worker","branch",List.of(),List.of("DEADLINE"),"tomorrow","同步"));
        assertThrows(IllegalArgumentException.class,()->service.register("task","worker","branch",List.of(),List.of("DEADLINE"),null,"同步"));
        verify(waits,never()).save(any());assertEquals(TaskWaitStatus.ACTIVE,wait.getStatus());
    }
    @Test void alreadyReturnedDependenciesAreDetectedBeforeSleeping() {
        var ready=child("returned","branch",AssignmentStatus.SUBMITTED);
        when(assignments.findByTaskIdAndAssignerNodeIdOrderByCreatedAtAsc("task","worker")).thenReturn(List.of(ready));
        assertTrue(service.dependenciesSatisfied("task","worker","branch",List.of("returned")));
        assertFalse(service.dependenciesSatisfied("task","worker","branch",List.of("returned","missing")));
    }
    @Test void deadlineWakeEventIsActuallyRunnableByQueue() throws Exception {
        var wait=waitFor("branch");wait.setWakeOnJson("[\"DEADLINE\"]");wait.setReason("同步结果");wait.setDeadlineAt(LocalDateTime.now().minusSeconds(2));
        when(waits.findByStatusOrderByCreatedAtAsc(TaskWaitStatus.ACTIVE)).thenReturn(List.of(wait));
        var tasks=mock(com.ainodes.modules.scheduling.infrastructure.persistence.WorkTaskRepository.class);
        var task=new com.ainodes.modules.scheduling.domain.WorkTask();task.setId("task");task.setStatus(com.ainodes.modules.scheduling.domain.TaskStatus.IN_PROGRESS);
        org.springframework.test.util.ReflectionTestUtils.setField(service,"tasks",tasks);
        when(tasks.lockById(anyString())).thenReturn(Optional.of(task));
        when(waits.wakeIfActive(anyString(),any())).thenReturn(1);
        service.wakeExpired();
        var event=ArgumentCaptor.forClass(Message.class);verify(messages).save(event.capture());
        assertEquals(MessageIntent.WAIT_DEADLINE,event.getValue().getIntent());assertTrue(event.getValue().isExecutionRequired());
        assertFalse(event.getValue().isProcessed());assertEquals("branch",event.getValue().getAssignmentId());
        verify(outbox).enqueue("worker",event.getValue().getId(),false);verify(waits).wakeIfActive(eq(wait.getId()),any());
        assertEquals(wait.getInstructionRevision(),event.getValue().getInstructionRevision());
    }
    @Test void dependencySelectionDoesNotTreatUnrelatedCompletedChildrenAsReady() {
        var child=child("child","other-branch",AssignmentStatus.COMPLETED);
        when(assignments.findByTaskIdAndAssignerNodeIdOrderByCreatedAtAsc("task","worker")).thenReturn(List.of(child));
        assertFalse(service.dependenciesSatisfied("task","worker","branch",List.of()));
    }
}
