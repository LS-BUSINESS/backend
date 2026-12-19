package com.shop.application.banner.controller;

import com.shop.application.banner.entity.Banner;
import com.shop.application.banner.repository.BannerRepository;

import com.shop.common.ApiException;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

@Tag(name = "Banners")
@RestController
@RequiredArgsConstructor
public class BannerController {

    private final BannerRepository repository;
    private final Clock clock;

    public record BannerDto(long id, String imageUrl, String title, String subtitle, String linkUrl, String mode,
                            int sortOrder, boolean active, Instant startsAt, Instant endsAt) {
        static BannerDto of(Banner b) {
            return new BannerDto(b.getId(), b.getImageUrl(), b.getTitle(), b.getSubtitle(), b.getLinkUrl(),
                    b.getMode(), b.getSortOrder(), b.isActive(), b.getStartsAt(), b.getEndsAt());
        }
    }

    public record BannerInput(
            @NotBlank @Size(max = 500) String imageUrl,
            @Size(max = 200) String title,
            @Size(max = 300) String subtitle,
            @Size(max = 500) String linkUrl,
            @NotBlank @Pattern(regexp = "RETAIL|WHOLESALE|ALL") String mode,
            Integer sortOrder,
            Boolean active,
            Instant startsAt,
            Instant endsAt) {
    }

    @GetMapping("/api/banners")
    @Transactional(readOnly = true)
    public List<BannerDto> visible(@RequestParam(defaultValue = "RETAIL") String mode) {
        String m = "WHOLESALE".equalsIgnoreCase(mode) ? "WHOLESALE" : "RETAIL";
        return repository.findVisible(m, clock.instant()).stream().map(BannerDto::of).toList();
    }

    @GetMapping("/api/admin/banners")
    @Transactional(readOnly = true)
    public List<BannerDto> all() {
        return repository.findAllByOrderBySortOrderAscIdAsc().stream().map(BannerDto::of).toList();
    }

    @PostMapping("/api/admin/banners")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public BannerDto create(@Valid @RequestBody BannerInput in) {
        Banner b = new Banner();
        apply(b, in);
        return BannerDto.of(repository.save(b));
    }

    @PutMapping("/api/admin/banners/{id}")
    @Transactional
    public BannerDto update(@PathVariable long id, @Valid @RequestBody BannerInput in) {
        Banner b = repository.findById(id).orElseThrow(() -> ApiException.notFound("Banner"));
        apply(b, in);
        return BannerDto.of(b);
    }

    @DeleteMapping("/api/admin/banners/{id}")
    @Transactional
    public ResponseEntity<Void> delete(@PathVariable long id) {
        Banner b = repository.findById(id).orElseThrow(() -> ApiException.notFound("Banner"));
        repository.delete(b);
        return ResponseEntity.noContent().build();
    }

    private void apply(Banner b, BannerInput in) {
        if (in.startsAt() != null && in.endsAt() != null && !in.endsAt().isAfter(in.startsAt())) {
            throw ApiException.badRequest("INVALID_DATES", "End date must be after start date");
        }
        b.setImageUrl(in.imageUrl().trim());
        b.setTitle(blankToNull(in.title()));
        b.setSubtitle(blankToNull(in.subtitle()));
        b.setLinkUrl(blankToNull(in.linkUrl()));
        b.setMode(in.mode());
        b.setSortOrder(in.sortOrder() == null ? 0 : in.sortOrder());
        b.setActive(in.active() == null || in.active());
        b.setStartsAt(in.startsAt());
        b.setEndsAt(in.endsAt());
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
