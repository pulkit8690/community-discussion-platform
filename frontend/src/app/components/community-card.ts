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
        @if (community().memberCount !== null) {
          <div class="fact">
            <dt>Members</dt>
            <dd data-testid="member-count">{{ community().memberCount }}</dd>
          </div>
        }
        <div class="fact">
          <dt>Created</dt>
          <dd class="fact__date">{{ community().createdAt | date: 'mediumDate' }}</dd>
        </div>
      </dl>
      <div class="card__action">
        <app-membership-button [community]="community()" (changed)="changed.emit()" />
      </div>
      @if (isLeader()) {
        <p class="card__admin"><a class="btn btn--quiet btn--small" [routerLink]="['/c', community().slug, 'admin']" data-testid="admin-link">Manage this community</a></p>
      }
      @if (community().admins.length > 0) {
        <h3 class="card__sub">Run by</h3>
        <ul class="people" data-testid="admins">
          @for (name of community().admins; track name) {
            <li>
              <span class="people__avatar" aria-hidden="true">{{ name.charAt(0).toUpperCase() }}</span>
              <span class="people__name">u/{{ name }}</span>
              <span class="pill" [class.pill--admin]="name === community().ownerName">{{ name === community().ownerName ? 'Owner' : 'Admin' }}</span>
            </li>
          }
        </ul>
      } @else if (community().ownerName === null) {
        <h3 class="card__sub">Run by</h3>
        <p class="card__about">Nobody (a starter community)</p>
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
