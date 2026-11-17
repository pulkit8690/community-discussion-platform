import { Component, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { CommunityResponse } from '../../api/api-types';
import { CommunitiesApi } from '../../api/communities-api';
import { ErrorView, describeError } from '../../core/problem';

@Component({
  selector: 'app-community-list-page',
  imports: [RouterLink],
  templateUrl: './community-list-page.html',
  styleUrl: './community-list-page.css',
})
export class CommunityListPage {
  private readonly api = inject(CommunitiesApi);

  protected readonly communities = signal<CommunityResponse[] | null>(null);
  protected readonly error = signal<ErrorView | null>(null);

  constructor() {
    this.load();
  }

  protected load(): void {
    this.error.set(null);
    this.api.list().subscribe({
      next: (list) => this.communities.set(list),
      error: (err: unknown) => this.error.set(describeError(err)),
    });
  }
}
