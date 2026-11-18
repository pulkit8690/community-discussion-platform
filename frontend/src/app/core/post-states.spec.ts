import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { TOKEN_STORAGE_KEY } from './auth.service';
import { PostStates } from './post-states';
import { fakeJwt } from './testing';

describe('PostStates: a late response must not undo what the person just did', () => {
  let states: PostStates;
  let http: HttpTestingController;

  beforeEach(() => {
    localStorage.clear();
    localStorage.setItem(TOKEN_STORAGE_KEY, fakeJwt(Math.floor(Date.now() / 1000) + 3600));
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])] });
    states = TestBed.inject(PostStates);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => localStorage.clear());

  const stateRequests = () => http.match((r) => r.url === '/api/me/post-states');
  const saveRequest = (id: number, method: string) => http.expectOne((r) => r.url === `/api/posts/${id}/save` && r.method === method);
  const state = (saved: boolean) => ({ myVote: 0, hidden: false, saved });

  it('a post-states answer that was requested BEFORE a save and arrives AFTER it does not flip the post back to "Save"', () => {
    states.load([7]);
    const [early] = stateRequests(); // the page just loaded; its answer is still on the way
    states.toggleSave(7); // the person clicks Save: optimistic
    expect(states.isSaved(7)).toBe(true);
    saveRequest(7, 'PUT').flush(null); // the server accepted it

    early.flush({ '7': state(false) }); // the OLD answer, computed before the save, arrives last

    expect(states.isSaved(7)).toBe(true);
  });

  it('the same holds for an unsave', () => {
    states.load([7]);
    const [early] = stateRequests();
    early.flush({ '7': state(true) }); // it was saved
    states.toggleSave(7); // unsave
    saveRequest(7, 'DELETE').flush(null);
    states.load([7]); // another page of the list asks again
    const [stale] = stateRequests();
    states.toggleSave(7); // the person saves it again while that answer is in flight
    saveRequest(7, 'PUT').flush(null);
    stale.flush({ '7': state(false) });
    expect(states.isSaved(7)).toBe(true);
  });

  it('only the post that changed is protected: the other posts in the same late answer are still merged', () => {
    states.load([7, 8]);
    const [early] = stateRequests();
    states.toggleSave(7);
    saveRequest(7, 'PUT').flush(null);

    early.flush({ '7': state(false), '8': state(true) });

    expect(states.isSaved(7)).toBe(true);
    expect(states.isSaved(8)).toBe(true);
  });

  it('an answer requested AFTER the change is believed (it is the server\'s newer truth)', () => {
    states.load([7]);
    const [early] = stateRequests();
    states.toggleSave(7);
    saveRequest(7, 'PUT').flush(null);
    early.flush({ '7': state(false) }); // ignored for post 7, as above

    states.load([7]); // asked again after the change
    const [fresh] = stateRequests();
    fresh.flush({ '7': state(false) }); // the post was unsaved from another tab in the meantime
    expect(states.isSaved(7)).toBe(false);
  });

  it('a save the server refuses is rolled back, and the late answer cannot resurrect the failed value', () => {
    states.load([7]);
    const [early] = stateRequests();
    states.toggleSave(7);
    saveRequest(7, 'PUT').flush({ title: 'x' }, { status: 500, statusText: 'Server Error' });
    expect(states.isSaved(7)).toBe(false); // rolled back
    early.flush({ '7': state(false) });
    expect(states.isSaved(7)).toBe(false);
  });

  it('without any local change the server answer is simply merged', () => {
    states.load([7]);
    const [early] = stateRequests();
    early.flush({ '7': state(true) });
    expect(states.isSaved(7)).toBe(true);
  });
});
