import { HttpErrorResponse } from '@angular/common/http';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { Observable, of, throwError } from 'rxjs';
import { signal } from '@angular/core';

import { AuthService } from '../auth/auth.service';

import { Household } from './household.models';
import { HouseholdCard } from './household-card';
import { HouseholdService } from './household.service';
import { Toast } from '../shared/toast';

const mine: Household = {
  id: 1,
  name: "Bill's household",
  timeZone: 'America/New_York',
  inviteCode: 'K7QM3XRP',
  members: [{ id: 2, displayName: 'Bill' }],
};
const theirs: Household = {
  id: 5,
  name: "Sam's household",
  timeZone: 'America/New_York',
  inviteCode: 'ABCD2345',
  members: [
    { id: 4, displayName: 'Sam' },
    { id: 2, displayName: 'Bill' },
  ],
};

describe('HouseholdCard', () => {
  async function render(
    join: () => Observable<Household> = () => of(theirs),
    current: Household | null = mine,
    place: 'home' | 'settings' = current ? 'settings' : 'home',
  ) {
    const households = {
      load: vi.fn(() => of(current)),
      create: vi.fn((name: string) => of({ ...mine, name })),
      join: vi.fn(join),
      regenerateInviteCode: vi.fn(() => of({ ...mine, inviteCode: 'NEWC0DE2' })),
    };
    await TestBed.configureTestingModule({
      imports: [HouseholdCard],
      providers: [
        provideRouter([]),
        { provide: HouseholdService, useValue: households },
        { provide: AuthService, useValue: { user: signal({ id: 2, email: 'bill@example.com', displayName: 'Bill' }) } },
      ],
    }).compileComponents();
    const fixture = TestBed.createComponent(HouseholdCard);
    fixture.componentRef.setInput('place', place);
    const changed = vi.fn();
    fixture.componentInstance.changed.subscribe(changed);
    await fixture.whenStable();
    const element = fixture.nativeElement as HTMLElement;
    const click = async (text: string) => {
      [...element.querySelectorAll('button')].find((b) => b.textContent?.trim() === text)!.click();
      await fixture.whenStable();
    };
    const typeCode = (value: string, id = 'invite-code') => {
      const input = element.querySelector<HTMLInputElement>(`#${id}`)!;
      input.value = value;
      input.dispatchEvent(new Event('input'));
    };
    return { element, households, click, typeCode, changed };
  }

  it('shows the members and the invite code in Settings (BILLIAMVT-49)', async () => {
    const { element } = await render();
    expect(element.querySelector('li')?.textContent).toBe('Bill');
    expect(element.querySelector('code')?.textContent).toBe('K7QM-3XRP');
  });

  describe('sharing the invite code (BILLIAMVT-70)', () => {
    /** Sets (or removes, with undefined) a browser feature on navigator for one test */
    const stub = (name: 'clipboard' | 'share', value: unknown) =>
      Object.defineProperty(navigator, name, { value, configurable: true, writable: true });
    afterEach(() => {
      stub('clipboard', undefined);
      stub('share', undefined);
      window.getSelection()?.removeAllRanges();
    });
    const settle = () => new Promise((resolve) => setTimeout(resolve));

    it('copies the code, says so in a toast, and the button reads Copied', async () => {
      const writeText = vi.fn(() => Promise.resolve());
      stub('clipboard', { writeText });
      const { element, click } = await render();

      await click('Copy');
      await settle();

      expect(writeText).toHaveBeenCalledWith('K7QM-3XRP');
      expect(TestBed.inject(Toast).message()).toBe('Invite code copied.');
      expect([...element.querySelectorAll('button')].some((b) => b.textContent?.trim() === 'Copied')).toBe(true);
      expect(element.querySelector('.notice')).toBeNull();
    });

    it("says so and selects the code when there's no clipboard, as on an http page", async () => {
      stub('clipboard', undefined);
      const { element, click } = await render();

      await click('Copy');

      expect(element.querySelector('.notice')?.textContent).toContain("Couldn't copy it here");
      expect(window.getSelection()?.toString()).toBe('K7QM-3XRP');
    });

    it('says so when the browser refuses to copy', async () => {
      stub('clipboard', { writeText: () => Promise.reject(new Error('denied')) });
      const { element, click } = await render();

      await click('Copy');
      await settle();

      expect(element.querySelector('.notice')?.textContent).toContain("Couldn't copy it here");
    });

    it("offers Share only where there's a share sheet, with the code and a link", async () => {
      const { element: without } = await render();
      expect([...without.querySelectorAll('button')].map((b) => b.textContent?.trim())).not.toContain('Share');

      TestBed.resetTestingModule();
      const share = vi.fn(() => Promise.resolve());
      stub('share', share);
      const { click } = await render();
      await click('Share');

      expect(share).toHaveBeenCalledWith({
        title: 'Join our household',
        text: 'Join our household on Housework Scheduler with the invite code K7QM-3XRP',
        url: document.baseURI,
      });
    });

    it('closing the share sheet is fine, but a failed share falls back to copying', async () => {
      const writeText = vi.fn(() => Promise.resolve());
      stub('clipboard', { writeText });
      stub('share', () => Promise.reject(new DOMException('closed', 'AbortError')));
      const { click } = await render();
      await click('Share');
      await settle();
      expect(writeText).not.toHaveBeenCalled();

      TestBed.resetTestingModule();
      stub('share', () => Promise.reject(new Error('failed')));
      const { click: clickAgain } = await render();
      await clickAgain('Share');
      await settle();
      expect(writeText).toHaveBeenCalledWith('K7QM-3XRP');
    });
  });

  it('warns before leaving a household the user is the only member of, then joins', async () => {
    const { element, households, click, typeCode, changed } = await render();
    typeCode('abcd-2345');
    await click('Join');

    expect(households.join).not.toHaveBeenCalled();
    expect(changed).not.toHaveBeenCalled();
    expect(element.textContent).toContain('it will be deleted along with its tasks');

    await click('Leave and join');
    expect(households.join).toHaveBeenCalledWith('abcd-2345');
    expect(element.querySelectorAll('li')).toHaveLength(2);
    // The week and backlog reload for the new household
    expect(changed).toHaveBeenCalledTimes(1);
  });

  it('cancelling does not join', async () => {
    const { households, click, typeCode } = await render();
    typeCode('abcd-2345');
    await click('Join');
    await click('Cancel');
    expect(households.join).not.toHaveBeenCalled();
  });

  it('asks for a code before confirming', async () => {
    const { element, click } = await render();
    await click('Join');
    expect(element.textContent).toContain('Enter an invite code.');
  });

  it('shows the error for an unknown code', async () => {
    const notFound = new HttpErrorResponse({ status: 404, error: { detail: 'No household has that invite code' } });
    const { element, click, typeCode } = await render(() => throwError(() => notFound));
    typeCode('zzzz-zzzz');
    await click('Join');
    await click('Leave and join');
    expect(element.textContent).toContain('No household has that invite code');
    expect(element.querySelector('li')?.textContent).toBe('Bill');
  });

  it('replaces the invite code', async () => {
    const { element, click, changed } = await render();
    await click('New code');
    expect(element.querySelector('code')?.textContent).toBe('NEWC-0DE2');
    expect(changed).not.toHaveBeenCalled();
  });

  it('shows nothing on the home page once the user has a household: it is in Settings (BILLIAMVT-49)', async () => {
    const { element } = await render(undefined, mine, 'home');
    expect(element.textContent?.trim()).toBe('');
  });

  describe('without a household', () => {
    it('offers to create one, named after the user, or to join one', async () => {
      const { element } = await render(undefined, null);
      expect(element.textContent).toContain('Set up your household');
      expect(element.querySelector<HTMLInputElement>('#household-name')?.value).toBe("Bill's household");
      expect(element.querySelector('#setup-invite-code')).not.toBeNull();
    });

    it('creates the household, then points to Settings for the invite code', async () => {
      const { element, households, click, typeCode, changed } = await render(undefined, null);
      typeCode('The Flat', 'household-name');
      await click('Create household');

      expect(households.create).toHaveBeenCalledWith('The Flat');
      // The week and backlog, hidden without a household, load now (found by the e2e tests, BILLIAMVT-47)
      expect(changed).toHaveBeenCalledTimes(1);
      expect(element.textContent).not.toContain('Set up your household');
      expect(element.querySelector('[role="status"]')?.textContent).toContain('The Flat is ready.');
      expect(element.querySelector('a[href="/settings"]')).not.toBeNull();
    });

    it('joins straight away, with no warning since there is nothing to leave', async () => {
      const { element, households, click, typeCode, changed } = await render(undefined, null);
      typeCode('abcd-2345', 'setup-invite-code');
      await click('Join household');

      expect(households.join).toHaveBeenCalledWith('abcd-2345');
      expect(changed).toHaveBeenCalledTimes(1);
      expect(element.textContent).toContain("Sam's household is ready.");
    });

    it('asks for a name', async () => {
      const { element, households, click, typeCode } = await render(undefined, null);
      typeCode('', 'household-name');
      await click('Create household');

      expect(households.create).not.toHaveBeenCalled();
      expect(element.textContent).toContain('Enter a name for your household.');
    });
  });
});
