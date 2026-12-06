import { Component } from '@angular/core';
import { RouterOutlet } from '@angular/router';
import { MepNotifyHost } from '@ui/shell';

/**
 * Component gốc. `<mep-notify-host>` đặt **đúng một lần ở đây** (không ở shell): toast chỉ nghe `MessageService` từ
 * `ngOnInit`, nên phải dựng ngay lúc khởi động; và các trang ngoài shell (lỗi đăng nhập, 404, showcase) cũng cần hiện
 * được thông báo.
 */
@Component({
  imports: [RouterOutlet, MepNotifyHost],
  selector: 'mep-root',
  styleUrl: './app.scss',
  templateUrl: './app.html',
})
export class App {}
