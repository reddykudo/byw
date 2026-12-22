package in.byw.contributor.profile.adapter.web;

import in.byw.contributor.profile.application.PublicPictureService;
import java.io.IOException;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile("sandbox")
class PublicPictureController {
    private final PublicPictureService pictures;

    PublicPictureController(PublicPictureService.Ownership ownership, PublicPictureService.Storage storage) {
        pictures = new PublicPictureService(ownership, storage);
    }

    @GetMapping("/images/contributors/{key}")
    ResponseEntity<byte[]> picture(@PathVariable String key) throws IOException {
        return pictures.find(key)
                .map(bytes -> ResponseEntity.ok().cacheControl(CacheControl.noStore())
                        .contentType(MediaType.parseMediaType("image/webp")).body(bytes))
                .orElseGet(() -> ResponseEntity.notFound().cacheControl(CacheControl.noStore()).build());
    }
}
