package com.ainodes.modules.canvas.application;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.util.function.Function;
import java.util.function.Supplier;

/** Planning holds no board lock or transaction; only the final application is serialized. */
@Service
public class CanvasPlanningService {
    private final BoardService boards;
    public CanvasPlanningService(BoardService boards) { this.boards=boards; }
    @Transactional(propagation=Propagation.NOT_SUPPORTED)
    public <P,T> T planAndApply(String expectedRevision, Supplier<P> planning, Function<P,T> application) {
        boards.requireCurrentRevision(expectedRevision);
        P plan=planning.get();
        return boards.mutate(expectedRevision,()->application.apply(plan));
    }
}
