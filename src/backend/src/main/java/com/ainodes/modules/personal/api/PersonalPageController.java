package com.ainodes.modules.personal.api;

import com.ainodes.modules.identity.domain.Account;
import com.ainodes.modules.personal.application.*;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
public class PersonalPageController {
    private final PersonalPageService pages;
    public PersonalPageController(PersonalPageService pages){this.pages=pages;}
    @GetMapping("/api/pages") public Object list(@RequestAttribute("currentAccount")Account a){return pages.list(a.getId());}
    @PostMapping("/api/pages") public Object create(@RequestAttribute("currentAccount")Account a,@RequestBody Map<String,Object> body){return pages.create(a.getId(),body);}
    @GetMapping("/api/pages/{id}") public Object get(@RequestAttribute("currentAccount")Account a,@PathVariable String id){return pages.get(a.getId(),id);}
    @PutMapping("/api/pages/{id}") public Object update(@RequestAttribute("currentAccount")Account a,@PathVariable String id,@RequestBody Map<String,Object> body){return pages.update(a.getId(),id,body);}
    @PostMapping("/api/pages/{id}/{action:publish|withdraw|archive|restore|delete}") public Object action(@RequestAttribute("currentAccount")Account a,@PathVariable String id,@PathVariable String action,@RequestBody Map<String,Object> body){return pages.transition(a.getId(),id,action,PersonalSupport.version(body.get("ifMatch")));}
    @GetMapping("/api/public/pages/{slug}") public Object publicPage(@PathVariable String slug,@RequestAttribute(value="currentAccount",required=false)Account a){return pages.published(slug,a==null?null:a.getId());}
    @GetMapping("/api/public/pages/{slug}/assets/{id}") public ResponseEntity<byte[]> publicAsset(@PathVariable String slug,@PathVariable String id,@RequestAttribute(value="currentAccount",required=false)Account a){return PersonalController.image(pages.publishedAsset(slug,a==null?null:a.getId(),id));}
}
