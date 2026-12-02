package com.ainodes.modules.personal.api;

import com.ainodes.modules.identity.domain.Account;
import com.ainodes.modules.personal.application.*;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import java.io.IOException;
import java.util.*;

@RestController
@RequestMapping("/api/personal")
public class PersonalController {
    private final PersonalHomeService home;private final PersonalProfileService profiles;private final FriendService friends;private final PersonalPageService pages;private final PersonalAssetService assets;private final PersonalNotificationService notices;
    public PersonalController(PersonalHomeService home,PersonalProfileService profiles,FriendService friends,PersonalPageService pages,PersonalAssetService assets,PersonalNotificationService notices){this.home=home;this.profiles=profiles;this.friends=friends;this.pages=pages;this.assets=assets;this.notices=notices;}
    @GetMapping("/home") public Object home(@RequestAttribute("currentAccount")Account a){return home.home(a.getId());}
    @GetMapping("/todos") public Object todos(@RequestAttribute("currentAccount")Account a){return home.todos(a.getId());}
    @GetMapping("/profile") public Object profile(@RequestAttribute("currentAccount")Account a){return profiles.get(a.getId(),a.getId());}
    @PatchMapping("/profile") public Object update(@RequestAttribute("currentAccount")Account a,@RequestBody Map<String,Object> body){return profiles.update(a.getId(),body);}
    @GetMapping("/users") public Object search(@RequestAttribute("currentAccount")Account a,@RequestParam String username){return profiles.search(a.getId(),username);}
    @GetMapping("/users/{id}") public Object user(@RequestAttribute("currentAccount")Account a,@PathVariable String id){return profiles.get(a.getId(),id);}
    @GetMapping("/users/{id}/pages") public Object userPages(@RequestAttribute("currentAccount")Account a,@PathVariable String id){return pages.visiblePages(id,a.getId());}
    @GetMapping("/users/{id}/avatar") public ResponseEntity<byte[]> avatar(@RequestAttribute("currentAccount")Account a,@PathVariable String id){return image(profiles.avatar(a.getId(),id));}
    @GetMapping("/friends") public Object friends(@RequestAttribute("currentAccount")Account a){return friends.friends(a.getId());}
    @DeleteMapping("/friends/{id}") public void remove(@RequestAttribute("currentAccount")Account a,@PathVariable String id){friends.remove(a.getId(),id);}
    @GetMapping("/friend-requests") public Object requests(@RequestAttribute("currentAccount")Account a){return friends.requests(a.getId());}
    @PostMapping("/friend-requests") public Object send(@RequestAttribute("currentAccount")Account a,@RequestBody Map<String,Object> body){return friends.send(a.getId(),PersonalSupport.text(body.get("accountId"),100,true));}
    @PostMapping("/friend-requests/{id}/{action:accept|decline|revoke}") public Object act(@RequestAttribute("currentAccount")Account a,@PathVariable String id,@PathVariable String action){return friends.act(a.getId(),id,action);}
    @GetMapping("/blocks") public Object blocks(@RequestAttribute("currentAccount")Account a){return friends.blocks(a.getId());}
    @PutMapping("/blocks/{id}") public void block(@RequestAttribute("currentAccount")Account a,@PathVariable String id){friends.block(a.getId(),id);}
    @DeleteMapping("/blocks/{id}") public void unblock(@RequestAttribute("currentAccount")Account a,@PathVariable String id){friends.unblock(a.getId(),id);}
    @GetMapping("/notifications") public Object notifications(@RequestAttribute("currentAccount")Account a){return notices.list(a.getId());}
    @PostMapping("/notifications/{id}/read") public void read(@RequestAttribute("currentAccount")Account a,@PathVariable String id){notices.read(a.getId(),id);}
    @PostMapping("/assets") public Object upload(@RequestAttribute("currentAccount")Account a,@RequestParam("file")MultipartFile file)throws IOException {
        if(file.getSize()>PersonalAssetService.MAX_BYTES)throw PersonalSupport.error(413,"图片最大 5 MB");
        return assets.upload(a.getId(),file.getBytes(),file.getContentType());
    }
    @GetMapping("/assets/{id}") public ResponseEntity<byte[]> asset(@RequestAttribute("currentAccount")Account a,@PathVariable String id){return image(assets.owned(a.getId(),id));}
    static ResponseEntity<byte[]> image(PersonalAssetService.Asset asset){return ResponseEntity.ok().contentType(MediaType.parseMediaType(asset.mediaType())).header("X-Content-Type-Options","nosniff").header("Cache-Control","private, no-store").header("Content-Security-Policy","default-src 'none'; sandbox").body(asset.bytes());}
}
