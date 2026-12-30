// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
import { afterNextRender, ChangeDetectionStrategy, Component, computed, DestroyRef, ElementRef, inject, Injector, Input, OnInit, signal } from '@angular/core';
import { MenuId, MenuSection } from '@core/services/menu.models';
import { AiChatsService } from '@core/services/ai-chats.service';
import { AiSolutionsService } from '@core/services/ai-solutions.service';
import { coerceBoolean } from '@shared/decorators/coercion';

@Component({
    selector: 'tb-menu-link',
    templateUrl: './menu-link.component.html',
    styleUrls: [],
    changeDetection: ChangeDetectionStrategy.OnPush,
    standalone: false
})
export class MenuLinkComponent implements OnInit {

  @Input() section: MenuSection;

  @Input()
  @coerceBoolean()
  collapsed = false;

  readonly active = signal(false);

  private chats = inject(AiChatsService);

  private countsChats = signal(false);

  private solutions = inject(AiSolutionsService);

  private elementRef = inject<ElementRef<HTMLElement>>(ElementRef);

  private destroyRef = inject(DestroyRef);

  private injector = inject(Injector);

  readonly needYou = computed(() => this.countsChats()
    ? this.chats.statusChats().filter(chat => this.chats.needsAttention(chat)).length + this.solutions.attention().length : 0);

  ngOnInit(): void {
    if (this.section?.id === MenuId.ai_assistant) {
      this.countsChats.set(true);
      this.chats.watchStatus();
      this.solutions.ensureLoaded();
      this.watchInView();
    }
  }

  private watchInView(): void {
    let inView = false;
    const observer = new IntersectionObserver(entries => {
      const shown = entries[entries.length - 1].isIntersecting;
      if (shown !== inView) {
        inView = shown;
        this.chats.menuCountShown(shown);
      }
    });
    afterNextRender(() => observer.observe(this.elementRef.nativeElement.closest('mat-sidenav') ?? this.elementRef.nativeElement),
      {injector: this.injector});
    this.destroyRef.onDestroy(() => {
      observer.disconnect();
      if (inView) {
        this.chats.menuCountShown(false);
      }
    });
  }

}
