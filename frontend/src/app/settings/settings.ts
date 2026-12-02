import { HttpErrorResponse } from '@angular/common/http';
import { Component, ElementRef, inject, signal, viewChild } from '@angular/core';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';

import { AuthService } from '../auth/auth.service';
import { errorMessage } from '../auth/error-message';
import { ServerStatus } from '../health/server-status';
import { Household } from '../household/household.models';
import { HouseholdCard } from '../household/household-card';
import { HouseholdService } from '../household/household.service';
import { focusLater } from '../shared/focus';
import { Toast } from '../shared/toast';

/**
 * Household settings (BILLIAMVT-46: rename; BILLIAMVT-49: members, invite code, joining), the
 * user's account, including changing the name and password (BILLIAMVT-68) and deleting it
 * (BILLIAMVT-41), and the server status.
 */
@Component({
  selector: 'app-settings',
  imports: [HouseholdCard, ReactiveFormsModule, RouterLink, ServerStatus],
  templateUrl: './settings.html',
  styleUrl: './settings.scss',
})
export class Settings {
  private readonly host = inject(ElementRef<HTMLElement>).nativeElement;
  private readonly router = inject(Router);
  private readonly households = inject(HouseholdService);
  private readonly formBuilder = inject(FormBuilder).nonNullable;
  protected readonly auth = inject(AuthService);
  /** The household card, to reload its members after I change my name (BILLIAMVT-68) */
  private readonly householdCard = viewChild(HouseholdCard);

  /** Null while loading, or if the user has no household. */
  protected readonly household = signal<Household | null>(null);
  protected readonly householdLoaded = signal(false);
  protected readonly renaming = signal(false);
  protected readonly saving = signal(false);
  protected readonly renameError = signal<string | null>(null);
  protected readonly renameForm = this.formBuilder.group({ name: ['', [Validators.required, Validators.maxLength(100)]] });

  private readonly toast = inject(Toast);

  /** Editing my name (BILLIAMVT-68), with registration's rules */
  protected readonly editingName = signal(false);
  protected readonly savingName = signal(false);
  protected readonly nameError = signal<string | null>(null);
  protected readonly nameForm = this.formBuilder.group({
    displayName: ['', [Validators.required, Validators.maxLength(100)]],
  });

  /** Changing my password (BILLIAMVT-68): the current one, then a new one of 8 to 72 characters */
  protected readonly changingPassword = signal(false);
  protected readonly savingPassword = signal(false);
  protected readonly currentPasswordError = signal<string | null>(null);
  protected readonly newPasswordError = signal<string | null>(null);
  protected readonly passwordForm = this.formBuilder.group({
    currentPassword: ['', Validators.required],
    newPassword: ['', [Validators.required, Validators.minLength(8), Validators.maxLength(72)]],
  });

  /** Deleting takes two steps: open the confirmation, then confirm with the password. */
  protected readonly confirming = signal(false);
  protected readonly deleting = signal(false);
  protected readonly error = signal<string | null>(null);
  protected readonly form = this.formBuilder.group({ password: ['', Validators.required] });

  constructor() {
    this.reloadHousehold();
  }

  /** After joining another household from the household card, its name shows here. */
  protected reloadHousehold(): void {
    this.households.load().subscribe({
      next: (household) => {
        this.household.set(household);
        this.householdLoaded.set(true);
      },
      // Deleting the account still works without it; the warning is just more general
      error: () => this.householdLoaded.set(true),
    });
  }

  protected startRename(household: Household): void {
    this.renameForm.setValue({ name: household.name });
    this.renameError.set(null);
    this.renaming.set(true);
  }

  protected cancelRename(): void {
    this.renaming.set(false);
    this.renameError.set(null);
  }

  protected saveName(): void {
    if (this.renameForm.invalid) {
      this.renameError.set('Enter a name of up to 100 characters.');
      return;
    }
    this.saving.set(true);
    this.renameError.set(null);
    this.households.update({ name: this.renameForm.controls.name.value.trim() }).subscribe({
      next: (household) => {
        this.household.set(household);
        this.renaming.set(false);
        this.saving.set(false);
      },
      error: (err: unknown) => {
        this.renameError.set(errorMessage(err));
        this.saving.set(false);
      },
    });
  }

  protected startName(current: string): void {
    this.nameForm.setValue({ displayName: current });
    this.nameError.set(null);
    this.editingName.set(true);
    focusLater(this.host, '#account-name');
  }

  protected cancelName(): void {
    this.editingName.set(false);
    this.nameError.set(null);
  }

  protected saveMyName(): void {
    const name = this.nameForm.controls.displayName.value.trim();
    if (!name || name.length > 100) {
      this.nameError.set('Enter a name of up to 100 characters.');
      focusLater(this.host, '#account-name');
      return;
    }
    this.savingName.set(true);
    this.nameError.set(null);
    this.auth.rename(name).subscribe({
      next: (user) => {
        this.savingName.set(false);
        this.editingName.set(false);
        this.toast.show(`Name saved: ${user.displayName}.`);
        // The household's members list (and the week's names) use the new name too
        this.reloadHousehold();
        this.householdCard()?.reload();
      },
      error: (err: unknown) => {
        this.nameError.set(errorMessage(err));
        this.savingName.set(false);
      },
    });
  }

  protected startPassword(): void {
    this.passwordForm.reset();
    this.currentPasswordError.set(null);
    this.newPasswordError.set(null);
    this.changingPassword.set(true);
    focusLater(this.host, '#current-password');
  }

  protected cancelPassword(): void {
    this.changingPassword.set(false);
    this.passwordForm.reset();
    this.currentPasswordError.set(null);
    this.newPasswordError.set(null);
  }

  protected savePassword(): void {
    const { currentPassword, newPassword } = this.passwordForm.getRawValue();
    this.currentPasswordError.set(currentPassword ? null : 'Enter your current password.');
    this.newPasswordError.set(
      newPassword.length >= 8 && newPassword.length <= 72 ? null : 'Enter a new password of 8 to 72 characters.',
    );
    if (this.currentPasswordError() || this.newPasswordError()) {
      focusLater(this.host, this.currentPasswordError() ? '#current-password' : '#new-password');
      return;
    }
    this.savingPassword.set(true);
    this.auth.changePassword(currentPassword, newPassword).subscribe({
      next: () => {
        this.savingPassword.set(false);
        this.changingPassword.set(false);
        this.passwordForm.reset();
        this.toast.show('Password changed. You are still signed in.');
      },
      error: (err: unknown) => {
        this.savingPassword.set(false);
        // A wrong current password is the likely one; say so on that field
        this.currentPasswordError.set(
          err instanceof HttpErrorResponse && err.status === 403 ? 'That password is incorrect.' : errorMessage(err),
        );
        focusLater(this.host, '#current-password');
      },
    });
  }

  protected consequence(household: Household | null): string {
    if (!household) {
      return 'Your account and everything linked to it will be deleted.';
    }
    return household.members.length === 1
      ? `You're the only member of ${household.name}, so it and all its tasks will be deleted too.`
      : `You'll be removed from ${household.name}. Its other members keep its tasks and history; tasks you completed will no longer show your name.`;
  }

  protected cancel(): void {
    this.confirming.set(false);
    this.form.reset();
    this.error.set(null);
  }

  protected delete(): void {
    if (this.form.invalid) {
      this.error.set('Enter your password to confirm.');
      return;
    }
    this.deleting.set(true);
    this.error.set(null);
    this.auth.deleteAccount(this.form.controls.password.value).subscribe({
      next: () => void this.router.navigate(['/login'], { queryParams: { deleted: 1 } }),
      error: (err: unknown) => {
        this.error.set(errorMessage(err));
        this.deleting.set(false);
      },
    });
  }
}
