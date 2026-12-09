package com.omniai.catalog;

import com.omniai.common.PageResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;

/**
 * API quản trị sản phẩm (US-08, UC-20). Cần HTTP Basic tài khoản admin (SecurityConfig, SRS Q-01).
 * Không có DELETE: sản phẩm chỉ bị ẩn (G-07).
 */
@RestController
@RequestMapping("/api/admin/products")
public class AdminProductController {

    private final ProductService service;

    public AdminProductController(ProductService service) {
        this.service = service;
    }

    @GetMapping
    public PageResponse<ProductView> list(@RequestParam(required = false) String q,
                                      @RequestParam(required = false) Boolean active,
                                      @PageableDefault(size = 20, sort = "id") Pageable pageable) {
        Page<Product> page = service.search(q, active, pageable);
        return PageResponse.of(page.map(ProductView::of));
    }

    @GetMapping("/{id}")
    public ProductView get(@PathVariable Long id) {
        return ProductView.of(service.get(id));
    }

    @PostMapping
    public ResponseEntity<ProductView> create(@Valid @RequestBody ProductRequest request) {
        Product created = service.create(request);
        return ResponseEntity.created(URI.create("/api/admin/products/" + created.getId())).body(ProductView.of(created));
    }

    @PutMapping("/{id}")
    public ProductView update(@PathVariable Long id, @Valid @RequestBody ProductRequest request) {
        return ProductView.of(service.update(id, request));
    }

    @PatchMapping("/{id}/active")
    public ProductView setActive(@PathVariable Long id, @Valid @RequestBody ActiveRequest request) {
        return ProductView.of(service.setActive(id, request.active()));
    }

    public record ActiveRequest(@NotNull(message = "bắt buộc") Boolean active) {
    }
}
