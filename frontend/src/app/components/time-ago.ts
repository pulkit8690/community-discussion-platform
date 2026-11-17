import { Component, computed, input } from '@angular/core';
import { absoluteTime, relativeTime } from '../core/time';

/** "5 minutes ago", with the exact local time in the tooltip. */
@Component({
  selector: 'app-time-ago',
  template: `<time [attr.datetime]="iso()" [title]="exact()">{{ relative() }}</time>`,
})
export class TimeAgo {
  readonly iso = input.required<string>();
  protected readonly relative = computed(() => relativeTime(this.iso()));
  protected readonly exact = computed(() => absoluteTime(this.iso()));
}
