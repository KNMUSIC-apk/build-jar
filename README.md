# RandomTP

Plugin `/rtp` cho Paper 1.21.x (Java 21): dịch chuyển ngẫu nhiên đến vị trí an toàn.

## Trạng thái

- Mã nguồn hoàn chỉnh theo đặc tả, qua cổng chất lượng của skill `minecraft-plugin-dev`.
- **Chưa có file JAR.** Môi trường build không truy cập được `repo.papermc.io` và Maven Central,
  nên chưa biên dịch được với Paper API. `javac` chỉ kiểm tra cú pháp: không có lỗi cú pháp,
  còn lại là lỗi thiếu package của Paper/Adventure.
- Chưa chạy trên server thật. Cần kiểm tra theo mục "Kiểm tra trên server" bên dưới.

## Build

Yêu cầu: JDK 21, Maven 3.9+, truy cập được `repo.papermc.io`, `repo.extendedclip.com` và Maven Central.

```
mvn -B clean package
```

Kết quả: `target/RandomTP-1.0.0.jar`. Plugin không shade thư viện: SQLite được khai báo trong
`libraries:` của `plugin.yml` và Paper tự tải khi bật.

## Cài đặt

1. Bỏ `RandomTP-1.0.0.jar` vào `plugins/`.
2. Khởi động server. Các file `config.yml`, `messages.yml`, `force-rtp.yml` được tạo trong `plugins/RandomTP/`.
3. Chỉnh `worlds:` trong `config.yml` (mỗi thế giới cần một khối). Thế giới không có khối = không RTP được.
4. `/rtp reload` sau khi sửa config.

Tùy chọn: PlaceholderAPI, WorldGuard, GriefPrevention.

## Lệnh

| Lệnh | Quyền | Ghi chú |
|---|---|---|
| `/rtp` | `randomtp.use` | Mở GUI nếu bật, không thì RTP thế giới hiện tại |
| `/rtp gui` | `randomtp.use` | Mở GUI (hoặc RTP thế giới hiện tại nếu GUI tắt) |
| `/rtp <world>` | `randomtp.use` + `randomtp.world.<world>` | |
| `/rtp back` | `randomtp.back` | Dùng một lần trong `back.ttl-seconds` |
| `/rtp cancel` | `randomtp.use` | Hủy tìm kiếm hoặc warmup đang chạy |
| `/rtp other <player> [world]` | `randomtp.admin` | Theo `force-rtp.yml` |
| `/rtp reload` | `randomtp.admin` | Reload config và messages (không reload DB) |
| `/rtp info [player]` | `randomtp.admin` | Hồi chiêu còn lại, thế giới cuối, thời điểm |
| `/rtp stats` | `randomtp.admin` | Thành công/thất bại theo thế giới, trong phiên |

Alias: `/randomtp`, `/wild`.

## Placeholder (cần PlaceholderAPI)

- `%randomtp_cooldown%`: số giây hồi chiêu còn lại.
- `%randomtp_can_use%`: `true` nếu hết hồi chiêu.
- `%randomtp_last_world%`: thế giới của lần RTP thành công gần nhất.

## Hành vi chính

- Tìm vị trí trên luồng phụ (tải chunk bất đồng bộ), kiểm tra khối và teleport trên luồng chính.
- Warmup đếm ngược; hủy khi di chuyển, nhận sát thương (trừ `ignored-damage-causes`), đổi thế giới hoặc thoát.
- Hồi chiêu thành công chỉ tính khi teleport thành công. Hồi chiêu tier: `randomtp.cooldown.<n>`, thấp nhất thắng.
- Tìm vị trí thất bại: chờ `cooldown.fail-seconds` (mặc định 5 giây) trước khi thử lại, để chống spam sinh chunk.
  Mốc này chỉ lưu trong bộ nhớ, reset khi restart.
- Cooldown và vị trí quay lại lưu trong SQLite (`plugins/RandomTP/data.db`), còn nguyên sau khi restart.
- `/rtp reload` dò lại WorldGuard/GriefPrevention, nên đổi `skip-protected-regions` có hiệu lực ngay.
- Thế giới có `min-radius < 0` hoặc `min-radius >= max-radius` bị tắt khi tải, kèm cảnh báo trong log.
- Plugin không có tính năng tiền: không dùng Vault, không có chi phí RTP.

## Chưa làm / khác đặc tả

- **Chưa biên dịch và chưa chạy thật** (xem Trạng thái).
- Ngôn ngữ: chỉ có `messages.yml` (tiếng Việt). Khóa `general.language` chưa dùng.
- `messages.force-legacy-colors`: chưa làm.
- Không có kiểm tra world border từ plugin border (ChunkyBorder, WorldBorder): chỉ dùng world border vanilla.
- Âm thanh dùng khóa Minecraft dạng `entity.enderman.teleport` (chữ thường, dấu chấm), không dùng tên enum
  `ENTITY_ENDERMAN_TELEPORT` như đặc tả.
- GUI slot 22 hiện hồi chiêu và thế giới cuối, không có số lần dùng trong ngày.
- Không hỗ trợ Folia (dùng Bukkit scheduler, `folia-supported: false`).
- Tích hợp WorldGuard và GriefPrevention dùng reflection, chưa kiểm chứng với API thật. Nếu lỗi, plugin ghi log
  một lần và bỏ qua kiểm tra vùng bảo vệ.

## Điểm cần kiểm chứng khi build lần đầu

- `org.bukkit.block.Biome#getKey()` có trên phiên bản Paper đang dùng.
- `World#getChunkAtAsync(x, z, false)` trả về `null` khi chunk chưa sinh (code coi `null` là một lần thử thất bại).
- Các phiên bản phụ thuộc: `paper-api 1.21.4`, `placeholderapi 2.11.6`, `sqlite-jdbc 3.47.1.0`. Chưa xác minh các
  phiên bản này tồn tại trên repo.

## Kiểm tra trên server

Theo tiêu chí nghiệm thu trong đặc tả. Ưu tiên:
1. `/rtp` trong overworld, đến đất rắn, không lava/nước.
2. Di chuyển trong warmup: hủy, không tính hồi chiêu.
3. Nhận sát thương trong warmup (trừ VOID/FALL): hủy.
4. Restart server: hồi chiêu còn nguyên.
5. `/rtp back` trong TTL; sau TTL báo hết hạn.
6. Thế giới có `min-radius >= max-radius`: plugin không crash, có log.
