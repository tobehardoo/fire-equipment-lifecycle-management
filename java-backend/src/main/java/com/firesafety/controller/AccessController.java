package com.firesafety.controller;

import com.firesafety.auth.BusinessActor;
import com.firesafety.auth.BusinessScopeDirectory;
import com.firesafety.auth.BusinessSelfRead;
import com.firesafety.common.Result;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/access")
public class AccessController {
    private final BusinessScopeDirectory directory;

    public AccessController(BusinessScopeDirectory directory) {
        this.directory = directory;
    }

    @GetMapping("/me")
    @BusinessSelfRead
    public Result<BusinessScopeDirectory.Access> currentAccess() {
        return Result.success(directory.access(BusinessActor.current()));
    }
}
