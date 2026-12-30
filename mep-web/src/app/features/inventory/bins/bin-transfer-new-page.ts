import { ChangeDetectionStrategy, Component, inject, viewChild } from '@angular/core';
import { Router } from '@angular/router';
import type { BinTransferCreateRequest } from '@api/generated';
import { TracksUnsavedChanges, UnsavedChanges } from '@core/forms';
import { RowCommands } from '@core/state';
import { Notifier } from '@shared/notify/notifier';
import { MepPageHeader } from '@ui';
import { BinTransferForm } from './bin-transfer-form';
import { BinTransferStore } from './bin-transfer.store';

/** Chuyển ô: một người làm, có hiệu lực ngay. */
@Component({
  selector: 'mep-bin-transfer-new-page',
  imports: [BinTransferForm, MepPageHeader],
  providers: [BinTransferStore, RowCommands, UnsavedChanges],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mep-page-header title="Chuyển ô" backLink="/inventory/bin-transfers" backLabel="Các lần chuyển ô" />
    <mep-bin-transfer-form
      [busy]="commands.busy()"
      [error]="commands.error()"
      (submitted)="transfer($event)"
      (cancelled)="leave()"
    />
  `,
})
export class BinTransferNewPage implements TracksUnsavedChanges {
  readonly unsaved = inject(UnsavedChanges);
  protected readonly commands = inject(RowCommands);
  private readonly store = inject(BinTransferStore);
  private readonly form = viewChild.required(BinTransferForm);
  private readonly router = inject(Router);
  private readonly notifier = inject(Notifier);

  protected transfer(body: BinTransferCreateRequest): void {
    this.commands.add(
      (key) => this.store.transfer(body, key),
      (moved) => {
        this.form().markSaved();
        this.notifier.info({ title: 'Đã chuyển ô', detail: `${String(moved.length)} dòng hàng đã sang ô mới.` });
        this.leave();
      },
    );
  }

  protected leave(): void {
    void this.router.navigate(['/inventory/bin-transfers']);
  }
}
