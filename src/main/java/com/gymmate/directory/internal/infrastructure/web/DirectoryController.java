package com.gymmate.directory.internal.infrastructure.web;

import com.gymmate.directory.internal.application.DirectoryService;
import com.gymmate.directory.internal.application.dto.GymPage;
import com.gymmate.directory.internal.application.dto.GymSearchPage;
import com.gymmate.shared.dto.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Public, without an account: see {@link DirectoryService} and the limits in RateLimitingService. */
@RestController
@RequestMapping("/api/directory/gyms")
@RequiredArgsConstructor
@Tag(name = "Public directory", description = "Gyms that chose to be listed. No sign-in needed.")
public class DirectoryController {

    private final DirectoryService directory;

    @GetMapping
    @Operation(summary = "Search listed gyms",
            description = "Matches every word of q (at most 60 characters) against gyms' names and cities; all "
                    + "gyms without it. 20 per page, by name.")
    public ResponseEntity<ApiResponse<GymSearchPage>> search(
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "1") int page) {
        return ResponseEntity.ok(ApiResponse.success(directory.search(q, page)));
    }

    @GetMapping("/{code}")
    @Operation(summary = "A listed gym's page", description = "404 for any code that isn't listed.")
    public ResponseEntity<ApiResponse<GymPage>> gym(@PathVariable String code) {
        return ResponseEntity.ok(ApiResponse.success(directory.gym(code)));
    }
}
