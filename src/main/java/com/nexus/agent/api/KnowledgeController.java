package com.nexus.agent.api;

import com.nexus.agent.knowledge.KnowledgeStore;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 知识库: 文档目录 / 检索。 */
@RestController
@RequestMapping("/api/knowledge")
public class KnowledgeController {

    private final KnowledgeStore store;

    public KnowledgeController(KnowledgeStore store) {
        this.store = store;
    }

    @GetMapping
    public List<Map<String, Object>> docs() {
        return store.all().stream().map(d -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", d.id());
            m.put("title", d.title());
            m.put("category", d.category());
            m.put("excerpt", d.content().length() > 120
                    ? d.content().substring(0, 120) + "…" : d.content());
            return m;
        }).toList();
    }

    @GetMapping("/{id}")
    public ResponseEntity<?> doc(@org.springframework.web.bind.annotation.PathVariable long id) {
        KnowledgeStore.Doc doc = store.get(id);
        if (doc == null) {
            return ResponseEntity.notFound().build();
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", doc.id());
        m.put("title", doc.title());
        m.put("category", doc.category());
        m.put("content", doc.content());
        return ResponseEntity.ok(m);
    }

    public record SearchRequest(String query, Integer topK) {}

    @PostMapping("/search")
    public Map<String, Object> search(@RequestBody SearchRequest body) {
        int k = body.topK() == null ? 5 : body.topK();
        return ApiSupport.ok("hits", store.search(body.query(), k));
    }
}
