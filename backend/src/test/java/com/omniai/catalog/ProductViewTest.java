package com.omniai.catalog;

import com.omniai.TestcontainersConfig;
import com.omniai.brain.BrainClient;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T-57.3: controller trả {@link ProductView} thay entity, JSON phải y như cũ. So từng sản phẩm của catalog seed: cây
 * JSON của view = cây JSON của entity (cùng tên field, giá trị, thứ tự), dùng đúng JsonMapper của app.
 */
@SpringBootTest
@Import(TestcontainersConfig.class)
@Transactional
class ProductViewTest {

    @Autowired
    ProductRepository products;
    @Autowired
    JsonMapper json;
    @MockitoBean
    BrainClient brainClient;

    @Test
    void viewJsonEqualsLegacyEntityJsonForWholeCatalog() {
        List<Product> all = products.findAll();
        assertThat(all).hasSizeGreaterThan(50);
        for (Product product : all) {
            JsonNode legacy = json.valueToTree(product);
            JsonNode view = json.valueToTree(ProductView.of(product));
            assertThat(view).as(product.getSku()).isEqualTo(legacy);
            assertThat(fieldNames(view)).as(product.getSku()).isEqualTo(fieldNames(legacy));
        }
    }

    private static List<String> fieldNames(JsonNode node) {
        return new ArrayList<>(node.propertyNames());
    }
}
