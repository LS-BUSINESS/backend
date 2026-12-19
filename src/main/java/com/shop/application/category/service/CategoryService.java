package com.shop.application.category.service;

import com.shop.application.category.entity.Category;
import com.shop.application.category.repository.CategoryRepository;

import com.shop.common.ApiException;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.text.Normalizer;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class CategoryService {

    private final CategoryRepository repository;

    public record CategoryDto(long id, String name, String slug, int sortOrder, long productCount) {
    }

    public record CategoryInput(
            @NotBlank @Size(max = 100) String name,
            @Size(max = 120) @Pattern(regexp = "^$|^[a-z0-9]+(-[a-z0-9]+)*$",
                    message = "Slug may contain lower-case letters, digits and dashes") String slug,
            Integer sortOrder) {
    }

    @Transactional(readOnly = true)
    public List<CategoryDto> list() {
        Map<Long, Long> counts = new HashMap<>();
        for (Object[] row : repository.countActiveProducts()) {
            counts.put(((Number) row[0]).longValue(), ((Number) row[1]).longValue());
        }
        return repository.findAllByOrderBySortOrderAscNameAsc().stream()
                .map(c -> new CategoryDto(c.getId(), c.getName(), c.getSlug(), c.getSortOrder(),
                        counts.getOrDefault(c.getId(), 0L)))
                .toList();
    }

    @Transactional
    public CategoryDto create(CategoryInput in) {
        Category c = new Category();
        apply(c, in);
        if (repository.existsBySlug(c.getSlug())) {
            throw ApiException.conflict("SLUG_TAKEN", "A category with slug '" + c.getSlug() + "' already exists");
        }
        repository.save(c);
        return new CategoryDto(c.getId(), c.getName(), c.getSlug(), c.getSortOrder(), 0);
    }

    @Transactional
    public CategoryDto update(long id, CategoryInput in) {
        Category c = repository.findById(id).orElseThrow(() -> ApiException.notFound("Category"));
        apply(c, in);
        if (repository.existsBySlugAndIdNot(c.getSlug(), id)) {
            throw ApiException.conflict("SLUG_TAKEN", "A category with slug '" + c.getSlug() + "' already exists");
        }
        return new CategoryDto(c.getId(), c.getName(), c.getSlug(), c.getSortOrder(), 0);
    }

    @Transactional
    public void delete(long id) {
        Category c = repository.findById(id).orElseThrow(() -> ApiException.notFound("Category"));
        try {
            repository.delete(c);
            repository.flush();
        } catch (org.springframework.dao.DataIntegrityViolationException e) {
            throw ApiException.conflict("CATEGORY_IN_USE", "Move or delete the products of this category first");
        }
    }

    private void apply(Category c, CategoryInput in) {
        c.setName(in.name().trim());
        String slug = in.slug() == null || in.slug().isBlank() ? slugify(in.name()) : in.slug();
        c.setSlug(slug);
        c.setSortOrder(in.sortOrder() == null ? 0 : in.sortOrder());
    }

    public static String slugify(String input) {
        String s = Normalizer.normalize(input, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .toLowerCase()
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("(^-+|-+$)", "");
        return s.isEmpty() ? "category-" + System.currentTimeMillis() % 100000 : s;
    }
}
