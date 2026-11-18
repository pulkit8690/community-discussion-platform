import { DatePipe } from '@angular/common';
import { Component, computed, input, output } from '@angular/core';
import { RouterLink } from '@angular/router';
import { CommunityResponse } from '../api/api-types';
import { MembershipButton } from './membership-button';

/** The right-hand card of a community page: about, created date, member count, admins, and the membership button. */
@Component({
  selector: 'app-community-card',
  imports: [DatePipe, RouterLink, MembershipButton],
  styleUrl: './community-card.css',
  template: `
    <section class="card" aria-label="About this community" data-testid="community-card">
      <h2 class="card__title">About c/{{ community().slug }}</h2>
      <p class="card__visibility">
        <span class="pill" [class.pill--private]="community().visibility === 'PRIVATE'" data-testid="visibility-badge">
          {{ community().visibility === 'PRIVATE' ? 'Private' : 'Public' }}
        </span>
      </p>
      @if (community().description) {
        <p class="card__about">{{ community().description }}</p>
      }
      <dl class="card__facts">
        <div>
          <dt>Created</dt>
          <dd>{{ community().createdAt | date: 'mediumDate' }}</dd>
        </div>
        @if (community().memberCount !== null) {
          <div>
            <dt>Members</dt>
            <dd data-testid="member-count">{{ community().memberCount }}</dd>
          </div>
        }
        @if (community().admins.length > 0) {
          <div>
            <dt>Run by</dt>
            <dd data-testid="admins">
              @for (name of community().admins; track name; let last = $last) {
                u/{{ name }}@if (!last) {, }
              }
            </dd>
          </div>
        } @else if (community().ownerName === null) {
          <div>
            <dt>Run by</dt>
            <dd>Nobody (a starter community)</dd>
          </div>
        }
      </dl>
      <app-membership-button [community]="community()" (changed)="changed.emit()" />
      @if (isLeader()) {
        <p class="card__admin"><a [routerLink]="['/c', community().slug, 'admin']" data-testid="admin-link">Manage this community</a></p>
      }
    </section>
  `,
})
export class CommunityCard {
  readonly community = input.required<CommunityResponse>();
  readonly changed = output<void>();

  protected readonly isLeader = computed(() => {
    const role = this.community().myMembership;
    return role !== null && role.status === 'ACTIVE' && (role.role === 'OWNER' || role.role === 'ADMIN');
  });
}
