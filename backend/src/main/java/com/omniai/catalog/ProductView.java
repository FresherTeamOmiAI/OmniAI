package com.omniai.catalog;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * JSON sản phẩm đầy đủ trả ra API (T-57.3): store {@code GET /api/products/{id}}, {@code /sku/{sku}/card} và CRUD admin.
 * Controller không trả thẳng entity {@link Product} nữa: đổi entity (thêm quan hệ, đổi tên field) không làm đổi hợp
 * đồng API, và không lộ field mới ngoài ý muốn. Hình dạng giữ đúng như JSON cũ của entity (cùng tên, cùng kiểu, cùng
 * thứ tự), có test so từng sản phẩm trong catalog ({@code ProductViewTest}). Jackson 3 xếp field của entity theo
 * bảng chữ cái, còn record đưa tham số constructor lên trước (kể cả khi {@code alphabetic = true}), nên ghi rõ thứ tự.
 */
@JsonPropertyOrder({"active", "barcode", "brand", "category", "createdAt", "description", "id", "imageKey",
        "imageLicenseNote", "imageSourceUrl", "imageUrl", "ingredientsInci", "name", "paoMonths", "prices", "sizeMl",
        "skinConcerns", "skinTypes", "sku", "sourceUrl", "stock", "updatedAt", "usageTime"})
public record ProductView(Long id, String sku, String name, String category, String description, Integer sizeMl,
                          Integer paoMonths, Map<String, Long> prices, int stock, boolean active, String barcode,
                          String sourceUrl, Instant createdAt, Instant updatedAt, String imageUrl, String brand,
                          String skinTypes, String skinConcerns, String usageTime, String ingredientsInci,
                          String imageKey, String imageSourceUrl, String imageLicenseNote) {

    public static ProductView of(Product p) {
        return new ProductView(p.getId(), p.getSku(), p.getName(), p.getCategory(), p.getDescription(), p.getSizeMl(),
                p.getPaoMonths(), p.getPrices() == null ? null : new LinkedHashMap<>(p.getPrices()), p.getStock(),
                p.isActive(), p.getBarcode(), p.getSourceUrl(), p.getCreatedAt(), p.getUpdatedAt(), p.getImageUrl(),
                p.getBrand(), p.getSkinTypes(), p.getSkinConcerns(), p.getUsageTime(), p.getIngredientsInci(),
                p.getImageKey(), p.getImageSourceUrl(), p.getImageLicenseNote());
    }
}
