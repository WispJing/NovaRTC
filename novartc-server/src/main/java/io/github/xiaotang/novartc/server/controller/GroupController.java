package io.github.xiaotang.novartc.server.controller;

import io.github.xiaotang.novartc.server.config.UserContextHolder;
import io.github.xiaotang.novartc.server.service.GroupManagementService;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/group")
@RequiredArgsConstructor
public class GroupController {
    private final GroupManagementService groups;

    @Data
    public static class Request {
        private String groupId;
        private String groupName;
        private List<String> userIds;
        private String userId;
        private String announcement;
        private Boolean muteAll;
        private String muteUntil;
        private String role;
    }

    @PostMapping("/create")
    public Map<String, Object> create(@RequestBody Request r) {
        return groups.create(user(), r);
    }

    @PostMapping("/detail")
    public Map<String, Object> detail(@RequestBody Request r) {
        return groups.detail(user(), r);
    }

    @PostMapping("/invite")
    public void invite(@RequestBody Request r) {
        groups.change(user(), r, "invite");
    }

    @PostMapping("/remove")
    public void remove(@RequestBody Request r) {
        groups.change(user(), r, "remove");
    }

    @PostMapping("/announcement")
    public void announcement(@RequestBody Request r) {
        groups.change(user(), r, "announcement");
    }

    @PostMapping("/mute")
    public void mute(@RequestBody Request r) {
        groups.change(user(), r, "mute");
    }

    @PostMapping("/mute-all")
    public void muteAll(@RequestBody Request r) {
        groups.change(user(), r, "mute-all");
    }

    @PostMapping("/role")
    public void role(@RequestBody Request r) {
        groups.change(user(), r, "role");
    }

    @PostMapping("/transfer")
    public void transfer(@RequestBody Request r) {
        groups.change(user(), r, "transfer");
    }

    @PostMapping("/leave")
    public void leave(@RequestBody Request r) {
        groups.change(user(), r, "leave");
    }

    @PostMapping("/dissolve")
    public void dissolve(@RequestBody Request r) {
        groups.change(user(), r, "dissolve");
    }

    private String user() {
        return UserContextHolder.getUserId();
    }
}
