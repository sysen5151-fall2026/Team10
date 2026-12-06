package com.drivescope.controller;

import com.drivescope.service.InstallationRetirementService;
import com.drivescope.service.RetirementInventory;
import java.io.IOException;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/retirement")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class RetirementController {
    private final InstallationRetirementService retirement;
    private final RetirementInventory inventory;

    @ExceptionHandler(IOException.class)
    @ResponseStatus(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE)
    public java.util.Map<String,String> storageUnavailable() {
        return java.util.Map.of("error", "Retirement storage unavailable. Restore storage; authorized retirement resumes automatically.");
    }

    @GetMapping
    public RetirementInventory.Inventory inventory() throws IOException { return inventory.inspect(); }

    @PostMapping("/complete")
    public InstallationRetirementService.Receipt complete(@RequestBody InstallationRetirementService.Decision decision) throws IOException {
        return retirement.complete(decision);
    }
}
