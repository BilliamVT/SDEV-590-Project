import { HttpErrorResponse } from '@angular/common/http';
import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { Observable, of, throwError } from 'rxjs';

import { AuthService } from '../auth/auth.service';
import { HealthService } from '../health/health.service';
import { Household } from '../household/household.models';
import { HouseholdService } from '../household/household.service';
import { Settings } from './settings';
import { Toast } from '../shared/toast';

const household = (memberCount: number): Household => ({
  id: 1,
  name: '123 Example Street',
  timeZone: 'America/New_York',
  inviteCode: 'K7QM3XRP',
  members: Array.from({ length: memberCount }, (_, i) => ({ id: i + 1, displayName: `Member ${i + 1}` })),
});

describe('Settings', () => {
  async function render(
    current: Household | null,
    deleteAccount: () => Observable<void> = () => of(undefined),
    update: (changes: { name: string }) => Observable<Household> = (changes) => of({ ...household(1), ...changes }),
    changePassword: (current: string, next: string) => Observable<void> = () => of(undefined),
  ) {
    const households = { load: () => of(current), update: vi.fn(update) };
    const user = signal({ id: 2, email: 'bill@example.com', displayName: 'Bill' });
    const auth = {
      user,
      deleteAccount: vi.fn(deleteAccount),
      rename: vi.fn((displayName: string) => {
        user.set({ ...user(), displayName });
        return of(user());
      }),
      changePassword: vi.fn(changePassword),
    };
    await TestBed.configureTestingModule({
      imports: [Settings],
      providers: [
        provideRouter([]),
        { provide: AuthService, useValue: auth },
        { provide: HouseholdService, useValue: households },
        { provide: HealthService, useValue: { status: () => of('UP') } },
      ],
    }).compileComponents();
    const router = TestBed.inject(Router);
    vi.spyOn(router, 'navigate').mockResolvedValue(true);
    const fixture = TestBed.createComponent(Settings);
    await fixture.whenStable();
    const element = fixture.nativeElement as HTMLElement;
    const click = async (text: string) => {
      [...element.querySelectorAll('button')].find((b) => b.textContent?.trim() === text)!.click();
      await fixture.whenStable();
    };
    const typePassword = (value: string) => {
      const input = element.querySelector<HTMLInputElement>('#delete-password')!;
      input.value = value;
      input.dispatchEvent(new Event('input'));
    };
    const typeName = (value: string) => {
      const input = element.querySelector<HTMLInputElement>('#household-name')!;
      input.value = value;
      input.dispatchEvent(new Event('input'));
    };
    const type = async (id: string, value: string) => {
      const input = element.querySelector<HTMLInputElement>(`#${id}`)!;
      input.value = value;
      input.dispatchEvent(new Event('input'));
      await fixture.whenStable();
    };
    const submit = async (formSelector: string) => {
      element.querySelector(formSelector)!.dispatchEvent(new Event('submit'));
      await fixture.whenStable();
    };
    return { auth, households, router, element, fixture, click, typePassword, typeName, type, submit };
  }

  it('has a way back to the week at the top (BILLIAMVT-69)', async () => {
    const { element } = await render(household(1));
    const link = element.querySelector<HTMLAnchorElement>('h2 + .actions a')!;
    expect(link.textContent?.trim()).toBe('Back to the week');
    expect(link.getAttribute('href')).toBe('/');
  });

  describe('my name and password (BILLIAMVT-68)', () => {
    it('edits my name, saves it, says so, and reloads the household', async () => {
      const { auth, households, element, click, type, submit } = await render(household(1));
      const loads = vi.spyOn(households, 'load');

      await click('Edit name');
      expect(element.querySelector<HTMLInputElement>('#account-name')?.value).toBe('Bill');
      await type('account-name', '  Billy Hogan ');
      await submit('form.rename');

      expect(auth.rename).toHaveBeenCalledWith('Billy Hogan');
      expect(element.querySelector('[aria-labelledby="account-title"] .setting .name')?.textContent).toContain('Billy Hogan');
      expect(TestBed.inject(Toast).message()).toBe('Name saved: Billy Hogan.');
      expect(loads).toHaveBeenCalled();
    });

    it('asks for a name, on the field', async () => {
      const { auth, element, click, type, submit } = await render(household(1));
      await click('Edit name');
      await type('account-name', '   ');
      await submit('form.rename');

      expect(auth.rename).not.toHaveBeenCalled();
      expect(element.querySelector('#account-name-error')?.textContent).toBe('Enter a name of up to 100 characters.');
      expect(element.querySelector('#account-name')?.getAttribute('aria-describedby')).toBe('account-name-error');
    });

    it('changes the password with the current one, and says this phone stays signed in', async () => {
      const { auth, element, click, type, submit } = await render(household(1));
      await click('Change password');
      await type('current-password', 'correct-horse');
      await type('new-password', 'battery-staple');
      await submit('form.password');

      expect(auth.changePassword).toHaveBeenCalledWith('correct-horse', 'battery-staple');
      expect(TestBed.inject(Toast).message()).toBe('Password changed. You are still signed in.');
      expect(element.querySelector('form.password')).toBeNull();
    });

    it('checks the fields first, then says when the current password is wrong', async () => {
      const { auth, element, click, type, submit } = await render(
        household(1),
        undefined,
        undefined,
        () => throwError(() => new HttpErrorResponse({ status: 403 })),
      );
      await click('Change password');
      await type('new-password', 'short');
      await submit('form.password');
      expect(auth.changePassword).not.toHaveBeenCalled();
      expect(element.querySelector('#current-password-error')?.textContent).toBe('Enter your current password.');
      expect(element.querySelector('#new-password-error')?.textContent).toBe('Enter a new password of 8 to 72 characters.');

      await type('current-password', 'wrong-one');
      await type('new-password', 'battery-staple');
      await submit('form.password');
      expect(element.querySelector('#current-password-error')?.textContent).toBe('That password is incorrect.');
    });
  });

  describe('household', () => {
    it('shows the household name', async () => {
      const { element } = await render(household(2));
      expect(element.textContent).toContain('123 Example Street');
    });

    it('renames the household', async () => {
      const { element, households, click, typeName } = await render(household(2));
      await click('Rename');
      expect(element.querySelector<HTMLInputElement>('#household-name')?.value).toBe('123 Example Street');

      typeName('  The Example House  ');
      await click('Save');

      expect(households.update).toHaveBeenCalledWith({ name: 'The Example House' });
      expect(element.querySelector('#household-name')).toBeNull();
      expect(element.textContent).toContain('The Example House');
    });

    it('cancelling keeps the old name', async () => {
      const { element, households, click, typeName } = await render(household(2));
      await click('Rename');
      typeName('Something else');
      await click('Cancel');

      expect(households.update).not.toHaveBeenCalled();
      expect(element.textContent).toContain('123 Example Street');
    });

    it('asks for a name, and cancelling clears the message', async () => {
      const { element, households, click, typeName } = await render(household(2));
      await click('Rename');
      typeName('');
      await click('Save');

      expect(households.update).not.toHaveBeenCalled();
      expect(element.textContent).toContain('Enter a name of up to 100 characters.');

      await click('Cancel');
      expect(element.textContent).not.toContain('Enter a name of up to 100 characters.');
    });

    it('shows a server error and keeps the form open', async () => {
      const failure = new HttpErrorResponse({ status: 0 });
      const { element, click } = await render(household(2), undefined, () => throwError(() => failure));
      await click('Rename');
      await click('Save');

      expect(element.textContent).toContain("The server couldn't be reached");
      expect(element.querySelector('#household-name')).not.toBeNull();
    });

    it('points to the home page when the user has no household', async () => {
      const { element } = await render(null);
      expect(element.textContent).toContain("You don't belong to a household yet");
      expect(element.querySelector('a[href="/"]')).not.toBeNull();
    });
  });

  it("shows the user's name and email", async () => {
    const { element } = await render(household(1));
    expect(element.textContent).toContain('Bill');
    expect(element.textContent).toContain('bill@example.com');
  });

  it('asks for confirmation before deleting', async () => {
    const { auth, element, click } = await render(household(1));
    expect(element.querySelector('#delete-password')).toBeNull();

    await click('Delete my account');

    expect(element.querySelector('#delete-password')).not.toBeNull();
    expect(auth.deleteAccount).not.toHaveBeenCalled();
  });

  it('warns that the household goes too when the user is its only member', async () => {
    const { element, click } = await render(household(1));
    await click('Delete my account');
    expect(element.textContent).toContain('123 Example Street, so it and all its tasks will be deleted too');
  });

  it('explains that other members keep the household', async () => {
    const { element, click } = await render(household(2));
    await click('Delete my account');
    expect(element.textContent).toContain("You'll be removed from 123 Example Street");
    expect(element.textContent).toContain('keep its tasks and history');
  });

  it('requires the password', async () => {
    const { auth, element, click } = await render(household(1));
    await click('Delete my account');
    await click('Permanently delete my account');
    expect(auth.deleteAccount).not.toHaveBeenCalled();
    expect(element.textContent).toContain('Enter your password to confirm.');
  });

  it('deletes the account and goes to the login page with a notice', async () => {
    const { auth, router, click, typePassword } = await render(household(1));
    await click('Delete my account');
    typePassword('correct-horse');
    await click('Permanently delete my account');

    expect(auth.deleteAccount).toHaveBeenCalledWith('correct-horse');
    expect(router.navigate).toHaveBeenCalledWith(['/login'], { queryParams: { deleted: 1 } });
  });

  it('shows the error for a wrong password and stays on the page', async () => {
    const forbidden = new HttpErrorResponse({ status: 403, error: { detail: 'Password is incorrect' } });
    const { router, element, click, typePassword } = await render(household(1), () => throwError(() => forbidden));
    await click('Delete my account');
    typePassword('wrong');
    await click('Permanently delete my account');

    expect(element.textContent).toContain('Password is incorrect');
    expect(router.navigate).not.toHaveBeenCalled();
  });

  it('cancelling closes the confirmation', async () => {
    const { auth, element, click } = await render(household(1));
    await click('Delete my account');
    await click('Cancel');
    expect(element.querySelector('#delete-password')).toBeNull();
    expect(auth.deleteAccount).not.toHaveBeenCalled();
  });

  it('shows the members, the invite code and the server status, moved from the home page (BILLIAMVT-49)', async () => {
    const { element } = await render(household(2));
    expect([...element.querySelectorAll('.members li')].map((li) => li.textContent)).toEqual(['Member 1', 'Member 2']);
    expect(element.querySelector('.invite code')?.textContent).toBe('K7QM-3XRP');
    expect(element.querySelector('#invite-code')).not.toBeNull();
    expect(element.textContent).toContain('The server and database are running.');
  });
});
