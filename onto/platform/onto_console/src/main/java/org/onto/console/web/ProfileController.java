package org.onto.console.web;

import jakarta.servlet.http.HttpServletRequest;
import org.onto.console.profile.ProfileRegistry;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** Profile 配置与发现接口（设计 §6）：config 读/写、discover 只读扫描。 */
@RestController
@RequestMapping("/api/v1/profile")
public class ProfileController {

    private final ProfileRegistry registry;
    private final WriteRequestGuard guard;

    public ProfileController(ProfileRegistry registry, WriteRequestGuard guard) {
        this.registry = registry;
        this.guard = guard;
    }

    @GetMapping("/config")
    public List<Map<String, Object>> config() {
        return registry.configItems();
    }

    @PostMapping("/discover")
    public Map<String, Object> discover() {
        return registry.discover();
    }

    @PutMapping("/config")
    public Map<String, Object> update(@RequestBody Map<String, Object> changes, HttpServletRequest request) {
        guard.verify(request);
        return registry.updateConfig(changes);
    }
}
