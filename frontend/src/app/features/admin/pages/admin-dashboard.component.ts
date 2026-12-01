import { AppDialogComponent } from '../../../shared/components/app-dialog/app-dialog.component';
import { OrderInformationComponent } from '../../order-information/order-information.component';
import { InformationModel } from '../../order-information/order-information.service';
import { CommonModule, isPlatformBrowser } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import {
  ChangeDetectorRef,
  Component,
  DestroyRef,
  HostListener,
  PLATFORM_ID,
  inject,
  OnInit,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import {
  AdminOrder,
  AdminOrderAddress,
  AdminOrderItem,
  AdminOrdersService,
  AdminOrderStatistics,
  ReviewRequestPreview,
} from '../services/admin-orders.service';
import { AdminEmailLog } from '../services/admin-email-log.model';
import { CopyOnClickDirective } from '../../../shared/directives/copy-on-click.directive';
import { AppButtonComponent } from '../../../shared/components/app-button/app-button.component';
import { AppInputComponent } from '../../../shared/components/app-input/app-input.component';
import { AppPaginationComponent } from '../../../shared/components/app-pagination/app-pagination.component';
import { AppSelectComponent } from '../../../shared/components/app-select/app-select.component';
import { downloadBlobInBrowser } from '../../../core/utils/browser-download';
import { StlViewerComponent } from '../../../shared/components/stl-viewer/stl-viewer.component';
import { of, Subscription, switchMap, timer } from 'rxjs';
import { AdminPage, loadAdminPage } from '../services/admin-page.model';

@Component({
  selector: 'app-admin-dashboard',
  standalone: true,
  imports: [
    AppDialogComponent,
    OrderInformationComponent,
    CommonModule,
    FormsModule,
    CopyOnClickDirective,
    AppButtonComponent,
    AppInputComponent,
    AppPaginationComponent,
    AppSelectComponent,
    StlViewerComponent,
    TranslatePipe,
  ],
  templateUrl: './admin-dashboard.component.html',
  styleUrl: './admin-dashboard.component.scss',
})
export class AdminDashboardComponent implements OnInit {
  private readonly translate = inject(TranslateService);
  private readonly isBrowser = isPlatformBrowser(inject(PLATFORM_ID));
  private readonly adminOrdersService = inject(AdminOrdersService);
  private readonly changeDetector = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);
  private detailRequest?: Subscription;
  private listRequest?: Subscription;
  private statisticsRequest?: Subscription;
  private unreadRequest?: Subscription;
  private requestedPage = 0;

  ordersPage: AdminPage<AdminOrder> | null = null;
  statistics: AdminOrderStatistics | null = null;
  selectedOrder: AdminOrder | null = null;
  selectedStatus = '';
  selectedPaymentMethod = 'OTHER';
  orderSearchTerm = '';
  paymentStatusFilter = 'ALL';
  orderStatusFilter = 'ALL';
  orderTypeFilter = 'ALL';
  showPrintDetails = false;
  mobileDetailOpen = false;
  filtersOpen = false;
  previewFile: Blob | null = null;
  previewItem: AdminOrderItem | null = null;
  previewLoading = false;
  previewError = false;
  loading = false;
  statisticsLoading = false;
  detailLoading = false;
  shippingAddressCopyStatus: 'copied' | 'failed' | 'missing' | null = null;
  confirmingPayment = false;
  trackingNumberDraft = '';
  savedTrackingNumber = '';
  savingTrackingNumber = false;
  trackingNumberError: string | null = null;
  updatingStatus = false;
  uploadingCadFiles = false;
  errorMessage: string | null = null;
  cadUploadFiles: File[] = [];
  deletingCadFileIds = new Set<string>();
  resendingEmailLogIds = new Set<string>();
  reviewRequestPreview: ReviewRequestPreview | null = null;
  reviewPreviewLoading = false;
  reviewSending = false;
  readonly orderStatusOptions = [
    'PENDING_PAYMENT',
    'PAID',
    'IN_PRODUCTION',
    'SHIPPED',
    'COMPLETED',
    'CANCELLED',
  ];
  readonly paymentMethodOptions = [
    'TWINT',
    'BANK_TRANSFER',
    'CARD',
    'CASH',
    'OTHER',
  ];
  readonly paymentStatusFilterOptions = [
    'ALL',
    'PENDING',
    'REPORTED',
    'RECEIVED',
    'COMPLETED',
  ];
  readonly orderStatusFilterOptions = [
    'ALL',
    'PENDING_PAYMENT',
    'PAID',
    'IN_PRODUCTION',
    'SHIPPED',
    'COMPLETED',
    'CANCELLED',
  ];
  private listScrollPosition = 0;
  private previewRequestedItemId: string | null = null;

  readonly orderTypeFilterOptions = [
    'ALL',
    'CAD',
    'SHOP',
    'CALCULATOR',
    'MIXED',
  ];
  readonly paymentMethodSelectOptions = this.paymentMethodOptions.map(
    (option) => ({
      label: option,
      value: option,
    }),
  );
  readonly paymentStatusFilterSelectOptions =
    this.paymentStatusFilterOptions.map((option) => ({
      label: option,
      value: option,
    }));
  readonly orderStatusFilterSelectOptions = this.orderStatusFilterOptions.map(
    (option) => ({
      label: option,
      value: option,
    }),
  );
  readonly orderTypeFilterSelectOptions = this.orderTypeFilterOptions.map(
    (option) => ({
      label: option,
      value: option,
    }),
  );
  readonly orderStatusSelectOptions = this.orderStatusOptions.map((option) => ({
    label: option,
    value: option,
  }));

  ngOnInit(): void {
    this.loadOrders();
  }

  unreadInformation = new Set<string>();
  get informationModels(): InformationModel[] {
    return (this.selectedOrder?.items || []).map((item, index) => ({
      label: `${index + 1}. ${this.itemDisplayName(item)}`,
      value: item.clientModelKey || item.id,
    }));
  }
  refreshUnreadInformation(): void {
    this.unreadRequest?.unsubscribe();
    this.unreadRequest = this.adminOrdersService
      .getUnreadInformation()
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (unread) => {
          this.unreadInformation = new Set(unread);
          this.changeDetector.markForCheck();
        },
        error: () => {
          /* Order list remains available. */
        },
      });
  }

  loadOrders(): void {
    this.refreshUnreadInformation();
    this.loadStatistics();
    this.requestOrders(this.requestedPage, { refreshDetails: true });
  }

  goToPage(page: number): void {
    this.requestOrders(page);
  }

  private requestOrders(
    page: number,
    { delay = 0, refreshDetails = false } = {},
  ): void {
    this.listRequest?.unsubscribe();
    this.requestedPage = page;
    this.loading = true;
    this.errorMessage = null;
    const filters = {
      q: this.orderSearchTerm.trim(),
      paymentStatus: this.paymentStatusFilter,
      orderStatus: this.orderStatusFilter,
      orderType: this.orderTypeFilter,
    };
    this.listRequest = (delay ? timer(delay) : of(0))
      .pipe(
        switchMap(() =>
          loadAdminPage(
            (index) => this.adminOrdersService.listOrders(index, filters),
            page,
          ),
        ),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe({
        next: (result) => {
          this.requestedPage = result.page;
          this.ordersPage = result;
          this.loading = false;
          const retained = result.items.find(
            (order) => order.id === this.selectedOrder?.id,
          );
          if (retained) {
            if (refreshDetails) {
              this.openDetails(retained.id, false);
            }
          } else {
            this.clearOrderSelection();
            if (result.items.length > 0) {
              this.openDetails(result.items[0].id, false);
            }
          }
          this.changeDetector.markForCheck();
        },
        error: () => {
          this.loading = false;
          this.ordersPage = null;
          this.clearOrderSelection();
          this.errorMessage = 'Impossibile caricare gli ordini.';
          this.changeDetector.markForCheck();
        },
      });
  }

  private loadStatistics(): void {
    this.statisticsRequest?.unsubscribe();
    this.statisticsLoading = true;
    this.statisticsRequest = this.adminOrdersService
      .getStatistics()
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (statistics) => {
          this.statistics = statistics;
          this.statisticsLoading = false;
          this.changeDetector.markForCheck();
        },
        error: () => {
          this.statistics = null;
          this.statisticsLoading = false;
          this.changeDetector.markForCheck();
        },
      });
  }

  onSearchChange(value: string): void {
    this.orderSearchTerm = value;
    this.requestOrders(0, { delay: 250 });
  }

  onPaymentStatusFilterChange(value: string): void {
    this.paymentStatusFilter = value || 'ALL';
    this.requestOrders(0);
  }

  onOrderStatusFilterChange(value: string): void {
    this.orderStatusFilter = value || 'ALL';
    this.requestOrders(0);
  }

  onOrderTypeFilterChange(value: string): void {
    this.orderTypeFilter = value || 'ALL';
    this.requestOrders(0);
  }

  openDetails(orderId: string, revealOnMobile = true): void {
    this.detailRequest?.unsubscribe();
    this.reviewRequestPreview = null;
    this.shippingAddressCopyStatus = null;
    if (this.selectedOrder?.id !== orderId) {
      this.closePreview();
      this.closePrintDetails();
    }
    const summaryOrder = this.ordersPage?.items.find(
      (order) => order.id === orderId,
    );
    if (summaryOrder && this.selectedOrder?.id !== orderId) {
      this.selectedOrder = summaryOrder;
      this.selectedStatus = summaryOrder.status;
      this.selectedPaymentMethod = summaryOrder.paymentMethod || 'OTHER';
      this.trackingNumberDraft = '';
      this.savedTrackingNumber = '';
      this.trackingNumberError = null;
    }
    if (revealOnMobile && this.isMobileViewport()) {
      this.listScrollPosition = window.scrollY;
      this.mobileDetailOpen = true;
      window.setTimeout(() => {
        document
          .querySelector('.detail-panel')
          ?.scrollIntoView({ block: 'start' });
      }, 0);
    }
    this.detailLoading = true;
    this.cadUploadFiles = [];
    this.detailRequest = this.adminOrdersService
      .getOrder(orderId)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (order) => {
          this.selectedOrder = order;
          this.selectedStatus = order.status;
          this.selectedPaymentMethod = order.paymentMethod || 'OTHER';
          this.savedTrackingNumber = order.trackingNumber ?? '';
          this.trackingNumberDraft = this.savedTrackingNumber;
          this.trackingNumberError = null;
          this.detailLoading = false;
          this.changeDetector.markForCheck();
        },
        error: () => {
          this.detailLoading = false;
          this.errorMessage = 'Impossibile caricare il dettaglio ordine.';
          this.changeDetector.markForCheck();
        },
      });
  }

  backToOrders(): void {
    this.mobileDetailOpen = false;
    this.closePreview();
    if (this.isBrowser) {
      window.setTimeout(
        () => window.scrollTo({ top: this.listScrollPosition }),
        0,
      );
    }
  }

  activeFilterCount(): number {
    return [
      this.orderSearchTerm.trim(),
      this.paymentStatusFilter !== 'ALL',
      this.orderStatusFilter !== 'ALL',
      this.orderTypeFilter !== 'ALL',
    ].filter(Boolean).length;
  }

  updatePaymentMethod(): void {
    if (!this.selectedOrder || this.confirmingPayment) {
      return;
    }

    this.confirmingPayment = true;
    this.adminOrdersService
      .updatePaymentMethod(this.selectedOrder.id, this.selectedPaymentMethod)
      .subscribe({
        next: (updatedOrder) => {
          this.confirmingPayment = false;
          this.applyOrderUpdate(updatedOrder);
        },
        error: () => {
          this.confirmingPayment = false;
          this.errorMessage = 'Aggiornamento metodo pagamento non riuscito.';
        },
      });
  }

  updateTrackingNumber(): void {
    const orderId = this.selectedOrder?.id;
    if (
      !orderId ||
      this.detailLoading ||
      this.savingTrackingNumber ||
      this.trackingNumberDraft.trim() === this.savedTrackingNumber
    ) {
      return;
    }

    this.trackingNumberError = null;
    this.savingTrackingNumber = true;
    this.adminOrdersService
      .updateTrackingNumber(orderId, this.trackingNumberDraft)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (updatedOrder) => {
          this.savingTrackingNumber = false;
          if (this.selectedOrder?.id === orderId) {
            this.savedTrackingNumber = updatedOrder.trackingNumber ?? '';
            this.trackingNumberDraft = this.savedTrackingNumber;
          }
          this.changeDetector.markForCheck();
        },
        error: (error: unknown) => {
          this.savingTrackingNumber = false;
          if (this.selectedOrder?.id === orderId) {
            this.trackingNumberError =
              error instanceof HttpErrorResponse && error.status === 400
                ? 'ADMIN_ORDERS.TRACKING_INVALID_NUMBER'
                : 'ADMIN_ORDERS.TRACKING_SAVE_ERROR';
          }
          this.changeDetector.markForCheck();
        },
      });
  }

  onCadFilesSelected(event: Event): void {
    const input = event.target as HTMLInputElement | null;
    this.cadUploadFiles = Array.from(input?.files ?? []);
  }

  uploadCadFiles(): void {
    if (
      !this.selectedOrder ||
      this.uploadingCadFiles ||
      this.cadUploadFiles.length === 0
    ) {
      return;
    }

    this.uploadingCadFiles = true;
    this.adminOrdersService
      .uploadCadFiles(this.selectedOrder.id, this.cadUploadFiles)
      .subscribe({
        next: (updatedOrder) => {
          this.uploadingCadFiles = false;
          this.cadUploadFiles = [];
          this.applyOrderUpdate(updatedOrder);
        },
        error: () => {
          this.uploadingCadFiles = false;
          this.errorMessage = 'Upload file CAD non riuscito.';
        },
      });
  }

  deleteCadFile(fileId: string): void {
    if (!this.selectedOrder || this.deletingCadFileIds.has(fileId)) {
      return;
    }

    this.deletingCadFileIds.add(fileId);
    this.adminOrdersService
      .deleteCadFile(this.selectedOrder.id, fileId)
      .subscribe({
        next: (updatedOrder) => {
          this.deletingCadFileIds.delete(fileId);
          this.applyOrderUpdate(updatedOrder);
        },
        error: () => {
          this.deletingCadFileIds.delete(fileId);
          this.errorMessage = 'Eliminazione file CAD non riuscita.';
        },
      });
  }

  updateStatus(): void {
    if (
      !this.selectedOrder ||
      this.updatingStatus ||
      !this.selectedStatus.trim()
    ) {
      return;
    }

    this.updatingStatus = true;
    this.adminOrdersService
      .updateOrderStatus(this.selectedOrder.id, {
        status: this.selectedStatus.trim(),
      })
      .subscribe({
        next: (updatedOrder) => {
          this.updatingStatus = false;
          this.applyOrderUpdate(updatedOrder);
        },
        error: () => {
          this.updatingStatus = false;
          this.errorMessage = 'Aggiornamento stato ordine non riuscito.';
        },
      });
  }

  resendEmail(log: AdminEmailLog): void {
    if (!this.selectedOrder || this.resendingEmailLogIds.has(log.id)) {
      return;
    }

    this.errorMessage = null;
    this.resendingEmailLogIds.add(log.id);
    this.adminOrdersService
      .resendEmail(this.selectedOrder.id, log.id)
      .subscribe({
        next: (updatedOrder) => {
          this.resendingEmailLogIds.delete(log.id);
          this.applyOrderUpdate(updatedOrder);
        },
        error: () => {
          this.resendingEmailLogIds.delete(log.id);
          this.errorMessage = 'Reinvio email non riuscito.';
        },
      });
  }

  canRequestReview(order: AdminOrder): boolean {
    return (
      ['SHIPPED', 'COMPLETED'].includes(order.status) &&
      !(order.emailLogs ?? []).some(
        (log) =>
          log.eventType === 'GOOGLE_REVIEW_REQUEST_CUSTOMER' &&
          ['SENT', 'UNKNOWN'].includes(log.status),
      )
    );
  }

  openReviewRequestPreview(): void {
    if (
      !this.selectedOrder ||
      this.reviewPreviewLoading ||
      !this.canRequestReview(this.selectedOrder)
    )
      return;
    const orderId = this.selectedOrder.id;
    this.reviewPreviewLoading = true;
    this.errorMessage = null;
    this.adminOrdersService.previewReviewRequest(orderId).subscribe({
      next: (preview) => {
        this.reviewPreviewLoading = false;
        if (this.selectedOrder?.id === orderId)
          this.reviewRequestPreview = preview;
        this.changeDetector.markForCheck();
      },
      error: () => {
        this.reviewPreviewLoading = false;
        this.errorMessage = this.translate.instant(
          'ADMIN_ORDERS.REVIEW_PREVIEW_ERROR',
        );
        this.changeDetector.markForCheck();
      },
    });
  }

  closeReviewRequestPreview(): void {
    if (!this.reviewSending) this.reviewRequestPreview = null;
  }

  sendReviewRequest(): void {
    if (!this.selectedOrder || !this.reviewRequestPreview || this.reviewSending)
      return;
    const orderId = this.selectedOrder.id;
    this.reviewSending = true;
    this.errorMessage = null;
    this.adminOrdersService.sendReviewRequest(orderId).subscribe({
      next: (updatedOrder) => {
        this.reviewSending = false;
        this.reviewRequestPreview = null;
        if (this.selectedOrder?.id === orderId) {
          this.applyOrderUpdate(updatedOrder);
          const attempt = updatedOrder.emailLogs.find(
            (log) => log.eventType === 'GOOGLE_REVIEW_REQUEST_CUSTOMER',
          );
          if (attempt?.status !== 'SENT') {
            this.errorMessage = this.translate.instant(
              'ADMIN_ORDERS.REVIEW_SEND_ERROR',
            );
          }
        }
        this.changeDetector.markForCheck();
      },
      error: () => {
        this.reviewSending = false;
        this.reviewRequestPreview = null;
        this.errorMessage = this.translate.instant(
          'ADMIN_ORDERS.REVIEW_SEND_ERROR',
        );
        if (this.selectedOrder?.id === orderId)
          this.openDetails(orderId, false);
        this.changeDetector.markForCheck();
      },
    });
  }

  downloadItemFile(itemId: string, filename: string): void {
    if (!this.selectedOrder) {
      return;
    }

    this.adminOrdersService
      .downloadOrderItemFile(this.selectedOrder.id, itemId)
      .subscribe({
        next: (blob) => {
          this.downloadBlob(blob, filename || `order-item-${itemId}`);
        },
        error: () => {
          this.errorMessage = 'Download file non riuscito.';
        },
      });
  }

  canPreviewItem(item: AdminOrderItem): boolean {
    return (item.originalFilename || '').trim().toLowerCase().endsWith('.stl');
  }

  openPreview(item: AdminOrderItem): void {
    if (!this.selectedOrder || !this.canPreviewItem(item)) {
      return;
    }

    this.previewItem = item;
    this.previewFile = null;
    this.previewError = false;
    this.previewLoading = true;
    this.previewRequestedItemId = item.id;
    this.adminOrdersService
      .downloadOrderItemFile(this.selectedOrder.id, item.id)
      .subscribe({
        next: (blob) => {
          if (this.previewRequestedItemId !== item.id) {
            return;
          }
          this.changeDetector.markForCheck();
          this.previewFile = blob;
          this.previewLoading = false;
        },
        error: () => {
          if (this.previewRequestedItemId !== item.id) {
            return;
          }
          this.changeDetector.markForCheck();
          this.previewLoading = false;
          this.previewError = true;
        },
      });
  }

  closePreview(): void {
    this.previewRequestedItemId = null;
    this.previewFile = null;
    this.previewItem = null;
    this.previewLoading = false;
    this.previewError = false;
  }

  previewViewerHeight(): number {
    if (!this.isBrowser || window.innerWidth > 1024) {
      return 520;
    }
    return Math.max(300, window.innerHeight - 170);
  }

  @HostListener('document:keydown.escape')
  closeOpenModal(): void {
    if (this.previewItem) {
      this.closePreview();
      return;
    }
    if (this.showPrintDetails) {
      this.closePrintDetails();
    }
  }

  downloadConfirmation(): void {
    if (!this.selectedOrder) {
      return;
    }

    this.adminOrdersService
      .downloadOrderConfirmation(this.selectedOrder.id)
      .subscribe({
        next: (blob) => {
          this.downloadBlob(
            blob,
            `conferma-${this.selectedOrder?.orderNumber || this.selectedOrder?.id}.pdf`,
          );
        },
        error: () => {
          this.errorMessage = 'Download conferma ordine non riuscito.';
        },
      });
  }

  downloadInvoice(): void {
    if (!this.selectedOrder) {
      return;
    }

    this.adminOrdersService
      .downloadOrderInvoice(this.selectedOrder.id)
      .subscribe({
        next: (blob) => {
          this.downloadBlob(
            blob,
            `fattura-${this.selectedOrder?.orderNumber || this.selectedOrder?.id}.pdf`,
          );
        },
        error: () => {
          this.errorMessage = 'Download fattura non riuscito.';
        },
      });
  }

  onStatusChange(value: string): void {
    this.selectedStatus = value ?? '';
  }

  onPaymentMethodChange(value: string): void {
    this.selectedPaymentMethod = value ?? 'OTHER';
  }

  openPrintDetails(): void {
    this.showPrintDetails = this.selectedOrder !== null;
  }

  closePrintDetails(): void {
    this.showPrintDetails = false;
  }

  getQualityLabel(layerHeight?: number): string {
    if (!layerHeight || Number.isNaN(layerHeight)) {
      return '-';
    }
    if (layerHeight <= 0.12) {
      return 'Alta';
    }
    if (layerHeight <= 0.2) {
      return 'Standard';
    }
    return 'Bozza';
  }

  isShopItem(item: AdminOrderItem): boolean {
    return String(item?.itemType ?? '').toUpperCase() === 'SHOP_PRODUCT';
  }

  itemDisplayName(item: AdminOrderItem): string {
    const displayName = (item.displayName || '').trim();
    if (displayName) {
      return displayName;
    }

    const shopName = (item.shopProductName || '').trim();
    if (shopName) {
      return shopName;
    }

    return (item.originalFilename || '').trim() || '-';
  }

  itemVariantLabel(item: AdminOrderItem): string | null {
    const variantLabel = (item.shopVariantLabel || '').trim();
    if (variantLabel) {
      return variantLabel;
    }

    const colorName = (item.shopVariantColorName || '').trim();
    return colorName || null;
  }

  isHexColor(value?: string): boolean {
    return (
      typeof value === 'string' &&
      /^#([0-9a-fA-F]{3}|[0-9a-fA-F]{6})$/.test(value)
    );
  }

  getItemMaterialLabel(item: AdminOrderItem): string {
    const variantName = (item.filamentVariantDisplayName || '').trim();
    const materialCode = (item.materialCode || '').trim();
    if (!variantName) {
      return materialCode || '-';
    }
    if (!materialCode) {
      return variantName;
    }
    const normalizedVariant = variantName.toLowerCase();
    const normalizedCode = materialCode.toLowerCase();
    return normalizedVariant.includes(normalizedCode)
      ? variantName
      : `${variantName} (${materialCode})`;
  }

  getItemColorLabel(item: AdminOrderItem): string {
    const shopColorName = (item.shopVariantColorName || '').trim();
    if (shopColorName) {
      return shopColorName;
    }

    const colorName = (item.filamentColorName || '').trim();
    const colorCode = (item.colorCode || '').trim();
    return colorName || colorCode || '-';
  }

  getItemColorHex(item: AdminOrderItem): string | null {
    const shopColorHex = (item.shopVariantColorHex || '').trim();
    if (this.isHexColor(shopColorHex)) {
      return shopColorHex;
    }

    const variantHex = (item.filamentColorHex || '').trim();
    if (this.isHexColor(variantHex)) {
      return variantHex;
    }
    const code = (item.colorCode || '').trim();
    if (this.isHexColor(code)) {
      return code;
    }
    return null;
  }

  getItemColorCodeSuffix(item: AdminOrderItem): string | null {
    const colorHex = this.getItemColorHex(item);
    if (!colorHex) {
      return null;
    }
    return colorHex === this.getItemColorLabel(item) ? null : colorHex;
  }

  formatSupports(value?: boolean): string {
    if (value === true) {
      return 'Sì';
    }
    if (value === false) {
      return 'No';
    }
    return '-';
  }

  formatSupportsState(value?: boolean): string {
    if (value === true) {
      return 'Supporti ON';
    }
    if (value === false) {
      return 'Supporti OFF';
    }
    return 'Supporti -';
  }

  showItemMaterial(item: AdminOrderItem): boolean {
    return !this.isShopItem(item);
  }

  showItemPrintDetails(item: AdminOrderItem): boolean {
    return !this.isShopItem(item);
  }

  hasShopItems(order: AdminOrder | null): boolean {
    return (order?.items || []).some((item) => this.isShopItem(item));
  }

  hasPrintItems(order: AdminOrder | null): boolean {
    return (order?.items || []).some((item) => !this.isShopItem(item));
  }

  isCadOrder(order: AdminOrder | null): boolean {
    return !!order?.isCadOrder;
  }

  cadUploadFileLabel(): string {
    if (this.cadUploadFiles.length === 0) {
      return 'Nessun file selezionato';
    }
    if (this.cadUploadFiles.length === 1) {
      return this.cadUploadFiles[0].name;
    }
    return `${this.cadUploadFiles.length} file selezionati`;
  }

  formatFileSize(bytes?: number): string {
    if (!bytes || bytes <= 0) {
      return '-';
    }
    if (bytes < 1024) {
      return `${bytes} B`;
    }
    if (bytes < 1024 * 1024) {
      return `${(bytes / 1024).toFixed(1)} KB`;
    }
    return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
  }

  isDeletingCadFile(fileId: string): boolean {
    return this.deletingCadFileIds.has(fileId);
  }

  printItems(order: AdminOrder | null): AdminOrderItem[] {
    return (order?.items || []).filter((item) => !this.isShopItem(item));
  }

  orderKind(order: AdminOrder | null): 'CAD' | 'SHOP' | 'CALCULATOR' | 'MIXED' {
    if (this.isCadOrder(order)) {
      return 'CAD';
    }
    const hasShop = this.hasShopItems(order);
    const hasPrint = this.hasPrintItems(order);

    if (hasShop && hasPrint) {
      return 'MIXED';
    }
    if (hasShop) {
      return 'SHOP';
    }
    return 'CALCULATOR';
  }

  orderKindLabel(order: AdminOrder | null): string {
    switch (this.orderKind(order)) {
      case 'CAD':
        return 'CAD';
      case 'SHOP':
        return 'Shop';
      case 'MIXED':
        return 'Misto';
      default:
        return 'Calcolatore';
    }
  }

  orderStatusTranslationKey(status?: string | null): string {
    const normalized = (status || 'PENDING_PAYMENT').trim().toUpperCase();
    return `ADMIN_ORDERS.STATUS.${normalized}`;
  }

  orderStatusClass(status?: string | null): string {
    const normalized = (status || '').trim().toLowerCase();
    return `order-status-badge--${normalized.replace(/_/g, '-')}`;
  }

  customerTypeLabel(order: AdminOrder | null): string | null {
    const normalized = (order?.billingCustomerType || '').trim().toUpperCase();
    switch (normalized) {
      case 'PRIVATE':
        return 'Privato';
      case 'BUSINESS':
        return 'Azienda';
      default:
        return normalized || null;
    }
  }

  customerDisplayName(order: AdminOrder | null): string {
    if (!order) {
      return '-';
    }

    const address = order.billingAddress;
    if ((order.billingCustomerType || '').trim().toUpperCase() === 'BUSINESS') {
      return (
        this.cleanValue(address?.companyName) ||
        this.cleanValue(address?.contactPerson) ||
        this.addressDisplayName(address)
      );
    }

    return this.addressDisplayName(address);
  }

  addressDisplayName(address?: AdminOrderAddress | null): string {
    const firstName = this.cleanValue(address?.firstName);
    const lastName = this.cleanValue(address?.lastName);
    const fullName = [firstName, lastName].filter(Boolean).join(' ');
    return (
      fullName ||
      this.cleanValue(address?.companyName) ||
      this.cleanValue(address?.contactPerson) ||
      '-'
    );
  }

  addressStreetLine(address?: AdminOrderAddress | null): string {
    const addressLine = [
      this.cleanValue(address?.addressLine1),
      this.cleanValue(address?.addressLine2),
    ]
      .filter(Boolean)
      .join(', ');
    return addressLine || '-';
  }

  addressCityLine(address?: AdminOrderAddress | null): string {
    const zipCity = [
      this.cleanValue(address?.zip),
      this.cleanValue(address?.city),
    ]
      .filter(Boolean)
      .join(' ');
    const countryCode = this.cleanValue(address?.countryCode);

    if (zipCity && countryCode) {
      return `${zipCity}, ${countryCode}`;
    }
    return zipCity || countryCode || '-';
  }

  addressOptionalValue(value?: string | null): string {
    return this.cleanValue(value) || '-';
  }

  effectiveShippingAddress(order: AdminOrder | null): AdminOrderAddress | null {
    if (!order) {
      return null;
    }
    if (order.shippingAddress) {
      return order.shippingAddress;
    }
    return order.shippingSameAsBilling ? (order.billingAddress ?? null) : null;
  }

  shippingAddressForCopy(order: AdminOrder): string | null {
    const address = this.effectiveShippingAddress(order);
    if (!address) return null;

    const name = [address.firstName, address.lastName]
      .map((part) => this.cleanValue(part))
      .filter(Boolean)
      .join(' ');
    const recipients = [address.companyName, name, address.contactPerson]
      .map((part) => this.cleanValue(part))
      .filter(Boolean);
    const street = this.cleanValue(address.addressLine1);
    const zip = this.cleanValue(address.zip);
    const city = this.cleanValue(address.city);
    const country = this.cleanValue(address.countryCode).toUpperCase();
    if (!recipients.length || !street || !zip || !city) return null;

    return [
      ...new Set(recipients),
      street,
      this.cleanValue(address.addressLine2),
      `${zip} ${city}`,
      country === 'CH' ? '' : country,
    ]
      .filter(Boolean)
      .join('\n');
  }

  onCopyShippingAddress(address: string | null): void {
    this.shippingAddressCopyStatus = address ? null : 'missing';
  }

  preferredLanguageLabel(order: AdminOrder | null): string {
    const normalized = (order?.preferredLanguage || '').trim().toLowerCase();
    switch (normalized) {
      case 'it':
        return 'Italiano';
      case 'en':
        return 'Inglese';
      case 'de':
        return 'Tedesco';
      case 'fr':
        return 'Francese';
      default:
        return normalized || '-';
    }
  }

  emailLogs(order: AdminOrder | null): AdminEmailLog[] {
    return order?.emailLogs ?? [];
  }

  emailEventLabel(eventType?: string): string {
    switch ((eventType || '').trim().toUpperCase()) {
      case 'ORDER_CONFIRMATION_CUSTOMER':
        return 'Conferma ordine cliente';
      case 'ORDER_NOTIFICATION_ADMIN':
        return 'Notifica nuovo ordine admin';
      case 'PAYMENT_REPORTED_CUSTOMER':
        return 'Pagamento segnalato';
      case 'PAYMENT_CONFIRMED_CUSTOMER':
        return 'Pagamento confermato / fattura';
      case 'ORDER_SHIPPED_CUSTOMER':
        return 'Ordine spedito';
      case 'GOOGLE_REVIEW_REQUEST_CUSTOMER':
        return this.translate.instant('ADMIN_ORDERS.REVIEW_EMAIL_LABEL');
      default:
        return eventType || '-';
    }
  }

  emailStatusLabel(status?: string): string {
    switch ((status || '').trim().toUpperCase()) {
      case 'SENT':
        return 'Inviata';
      case 'FAILED':
        return 'Fallita';
      case 'SKIPPED':
        return 'Saltata';
      case 'UNKNOWN':
        return this.translate.instant('ADMIN.EMAIL_STATUS_UNKNOWN');
      default:
        return status || '-';
    }
  }

  emailStatusClass(status?: string): string {
    switch ((status || '').trim().toUpperCase()) {
      case 'SENT':
        return 'email-status--sent';
      case 'FAILED':
        return 'email-status--failed';
      case 'SKIPPED':
        return 'email-status--skipped';
      default:
        return 'email-status--neutral';
    }
  }

  isResendingEmailLog(emailLogId: string): boolean {
    return this.resendingEmailLogIds.has(emailLogId);
  }

  downloadItemLabel(item: AdminOrderItem): string {
    return this.isShopItem(item) ? 'Scarica modello' : 'Scarica file';
  }

  isSelected(orderId: string): boolean {
    return this.selectedOrder?.id === orderId;
  }

  private applyOrderUpdate(updatedOrder: AdminOrder): void {
    if (this.selectedOrder?.id === updatedOrder.id) {
      this.detailRequest?.unsubscribe();
      this.detailLoading = false;
      this.selectedOrder = updatedOrder;
      this.selectedStatus = updatedOrder.status;
      this.selectedPaymentMethod =
        updatedOrder.paymentMethod || this.selectedPaymentMethod;
    }
    this.requestOrders(this.requestedPage);
    this.loadStatistics();
    this.changeDetector.markForCheck();
  }

  private clearOrderSelection(): void {
    this.detailRequest?.unsubscribe();
    this.detailLoading = false;
    this.mobileDetailOpen = false;
    this.reviewRequestPreview = null;
    this.cadUploadFiles = [];
    this.closePreview();
    this.closePrintDetails();
    this.selectedOrder = null;
    this.selectedStatus = '';
  }

  private downloadBlob(blob: Blob, filename: string): void {
    if (!this.isBrowser) {
      return;
    }
    downloadBlobInBrowser(blob, filename);
  }

  private cleanValue(value?: string | null): string {
    return (value || '').trim();
  }

  private isMobileViewport(): boolean {
    return this.isBrowser && window.matchMedia('(max-width: 1024px)').matches;
  }
}
