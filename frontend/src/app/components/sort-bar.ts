import { Component, computed, input, output } from '@angular/core';
import { FEED_PERIODS, FEED_SORTS, FeedPeriodName, FeedSortName, usesPeriod } from '../api/feed-api';

const SORT_LABELS: Record<FeedSortName, string> = { hot: 'Hot', new: 'New', top: 'Top', rising: 'Rising', controversial: 'Controversial' };
const PERIOD_LABELS: Record<FeedPeriodName, string> = {
  hour: 'Past hour', day: 'Past 24 hours', week: 'Past week', month: 'Past month', year: 'Past year', all: 'All time (last 365 days)',
};

/** Parse a ?sort= value from the URL; anything unknown is the default, so a hand-edited link never breaks the page. */
export function parseSort(value: string | undefined): FeedSortName {
  return FEED_SORTS.find((s) => s === value) ?? 'hot';
}

export function parsePeriod(value: string | undefined): FeedPeriodName {
  return FEED_PERIODS.find((p) => p === value) ?? 'day';
}

/**
 * The sort dropdown (Hot, New, Top, Rising, Controversial) and, for Top and Controversial only, a time filter. It reports the
 * choice; the page puts it in the URL (?sort=&t=), so Back, Forward and sharing a link all keep it.
 */
@Component({
  selector: 'app-sort-bar',
  styleUrl: './sort-bar.css',
  template: `
    <div class="sort-bar" role="group" aria-label="Sort posts">
      <label class="sort-bar__field">
        <span class="sort-bar__label">Sort</span>
        <select data-testid="sort-select" [value]="sort()" (change)="changed.emit({ sort: $any($event.target).value, period: period() })">
          @for (s of sorts; track s) {
            <option [value]="s" [selected]="s === sort()">{{ label(s) }}</option>
          }
        </select>
      </label>
      @if (showPeriod()) {
        <label class="sort-bar__field">
          <span class="sort-bar__label">Time</span>
          <select data-testid="period-select" [value]="period()" (change)="changed.emit({ sort: sort(), period: $any($event.target).value })">
            @for (p of periods; track p) {
              <option [value]="p" [selected]="p === period()">{{ periodLabel(p) }}</option>
            }
          </select>
        </label>
      }
    </div>
  `,
})
export class SortBar {
  readonly sort = input.required<FeedSortName>();
  readonly period = input.required<FeedPeriodName>();
  readonly changed = output<{ sort: FeedSortName; period: FeedPeriodName }>();

  protected readonly sorts = FEED_SORTS;
  protected readonly periods = FEED_PERIODS;
  protected readonly showPeriod = computed(() => usesPeriod(this.sort()));

  protected label(s: FeedSortName): string {
    return SORT_LABELS[s];
  }

  protected periodLabel(p: FeedPeriodName): string {
    return PERIOD_LABELS[p];
  }
}
