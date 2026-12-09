package com.omniai.sync;

/**
 * Sàn báo mã sản phẩm hub đang lưu không còn (sản phẩm bị xoá trên sàn, simulator khởi động lại). Gửi giá / tồn lên mã
 * đó sẽ lỗi mãi, nên {@link ProductSyncService} xếp lại dòng PRODUCT để connector tạo lại sản phẩm (T-58.4).
 * Dòng giá / tồn vẫn thử lại theo backoff; tạo lại sản phẩm gửi kèm giá, tồn nên thường xong luôn.
 */
public class ListingGoneException extends SyncException {

    public ListingGoneException(String message, Throwable cause) {
        super(message, true, cause);
    }
}
