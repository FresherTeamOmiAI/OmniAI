package com.omniai.profile;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** T-58.1: ai-brain đọc hồ sơ mỗi câu chat; nhớ ngắn hạn (cả "chưa có hồ sơ"), xoá khi hồ sơ đổi. */
class ProfileReadCacheTest {

    @Test
    void repeatedReadsHitMemoryUntilTheProfileChanges() {
        SkinProfileService service = mock(SkinProfileService.class);
        SkinProfileView view = mock(SkinProfileView.class);
        when(service.get(7L)).thenReturn(view);
        ProfileReadCache cache = new ProfileReadCache(Duration.ofSeconds(60));
        InternalProfileController controller = new InternalProfileController(service, cache);

        assertThat(controller.get(7L)).isSameAs(view);
        assertThat(controller.get(7L)).isSameAs(view);
        verify(service, times(1)).get(7L);

        cache.evict(7L); // SkinProfileService.save / delete, PersonalDataService.erase gọi
        controller.get(7L);
        verify(service, times(2)).get(7L);
    }

    @Test
    void missingProfileIsRememberedToo() {
        SkinProfileService service = mock(SkinProfileService.class);
        when(service.get(8L)).thenThrow(new SkinProfileService.ProfileNotFound());
        ProfileReadCache cache = new ProfileReadCache(Duration.ofSeconds(60));
        InternalProfileController controller = new InternalProfileController(service, cache);

        assertThatThrownBy(() -> controller.get(8L)).isInstanceOf(SkinProfileService.ProfileNotFound.class);
        assertThatThrownBy(() -> controller.get(8L)).isInstanceOf(SkinProfileService.ProfileNotFound.class);
        verify(service, times(1)).get(8L);
        assertThat(cache.size()).isEqualTo(1);
    }
}
