package com.ainodes.modules.canvas.api;

import com.ainodes.modules.canvas.application.BoardService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/board")
public class BoardController {
    private final BoardService service;
    public BoardController(BoardService service) { this.service=service; }
    @GetMapping public ResponseEntity<BoardService.Snapshot> get() {
        var snapshot=service.snapshot();
        return ResponseEntity.ok().eTag(Long.toString(snapshot.revision())).body(snapshot);
    }
    @PutMapping public ResponseEntity<BoardService.Snapshot> save(@RequestBody BoardService.SaveRequest request) {
        var snapshot=service.save(request);
        return ResponseEntity.ok().eTag(Long.toString(snapshot.revision())).body(snapshot);
    }
}
