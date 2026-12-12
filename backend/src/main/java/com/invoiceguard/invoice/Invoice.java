package com.invoiceguard.invoice;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

@Entity
@Table(name = "invoice")
public class Invoice {

	public enum Status {
		DRAFT, ISSUED, VOID, WRITTEN_OFF
	}

	@Embeddable
	public record Line(String description, @Column(precision = 12, scale = 4) BigDecimal quantity,
			@Column(precision = 19, scale = 4) BigDecimal unitPrice,
			@Column(precision = 7, scale = 4) BigDecimal discountPercent, UUID taxCodeId, String taxCodeName,
			@Column(precision = 19, scale = 4) BigDecimal gross, @Column(precision = 19, scale = 4) BigDecimal discount,
			@Column(precision = 19, scale = 4) BigDecimal net, @Column(precision = 19, scale = 4) BigDecimal tax,
			@Column(precision = 19, scale = 4) BigDecimal total) {
	}

	/** One tax part of one line, with the rate that was applied. */
	@Embeddable
	public record LineTax(int lineIndex, String name, @Column(precision = 7, scale = 4) BigDecimal rate,
			@Column(precision = 19, scale = 4) BigDecimal amount) {
	}

	@Id
	@GeneratedValue
	@UuidGenerator(style = UuidGenerator.Style.VERSION_7)
	private UUID id;

	private UUID organizationId;

	private UUID customerId;

	@Enumerated(EnumType.STRING)
	private Status status = Status.DRAFT;

	private String number;

	private String currency;

	private LocalDate issueDate;

	private LocalDate dueDate;

	private String reference;

	private String notes;

	@Column(precision = 19, scale = 4)
	private BigDecimal subtotal;

	@Column(precision = 19, scale = 4)
	private BigDecimal discountTotal;

	@Column(precision = 19, scale = 4)
	private BigDecimal taxTotal;

	@Column(precision = 19, scale = 4)
	private BigDecimal total;

	@ElementCollection
	@CollectionTable(name = "invoice_line", joinColumns = @JoinColumn(name = "invoice_id"))
	@OrderColumn(name = "position")
	private List<Line> lines = new ArrayList<>();

	@ElementCollection
	@CollectionTable(name = "invoice_line_tax", joinColumns = @JoinColumn(name = "invoice_id"))
	@OrderColumn(name = "position")
	private List<LineTax> lineTaxes = new ArrayList<>();

	private String sellerSnapshot;

	private String buyerSnapshot;

	private Instant issuedAt;

	private UUID issuedBy;

	private Instant voidedAt;

	private UUID voidedBy;

	private String voidReason;

	private Instant writtenOffAt;

	private UUID writtenOffBy;

	@Column(precision = 19, scale = 4)
	private BigDecimal writtenOffAmount;

	@Column(precision = 19, scale = 4)
	private BigDecimal amountPaid = BigDecimal.ZERO;

	@Column(precision = 19, scale = 4)
	private BigDecimal amountCredited = BigDecimal.ZERO;

	private String writeOffReason;

	private UUID createdBy;

	private Instant createdAt;

	private Instant updatedAt;

	@Version
	private long version;

	protected Invoice() {
	}

	Invoice(UUID organizationId, UUID createdBy) {
		this.organizationId = organizationId;
		this.createdBy = createdBy;
		this.createdAt = Instant.now();
	}

	/** Replaces a draft's content. Only drafts change; the database refuses anything else too. */
	void updateDraft(UUID customerId, String currency, LocalDate issueDate, LocalDate dueDate, String reference,
			String notes, List<Line> lines, List<LineTax> lineTaxes, InvoiceCalculator.Result totals) {
		requireDraft();
		this.customerId = customerId;
		this.currency = currency;
		this.issueDate = issueDate;
		this.dueDate = dueDate;
		this.reference = reference;
		this.notes = notes;
		replace(this.lines, lines);
		replace(this.lineTaxes, lineTaxes);
		this.subtotal = totals.subtotal();
		this.discountTotal = totals.discountTotal();
		this.taxTotal = totals.taxTotal();
		this.total = totals.total();
		this.updatedAt = Instant.now();
	}

	void issue(String number, String sellerSnapshot, String buyerSnapshot, UUID userId) {
		requireDraft();
		this.number = number;
		this.sellerSnapshot = sellerSnapshot;
		this.buyerSnapshot = buyerSnapshot;
		this.issuedAt = Instant.now();
		this.issuedBy = userId;
		this.status = Status.ISSUED;
		this.updatedAt = issuedAt;
	}

	void voidIt(String reason, UUID userId) {
		this.status = Status.VOID;
		this.voidReason = reason;
		this.voidedAt = Instant.now();
		this.voidedBy = userId;
		this.updatedAt = voidedAt;
	}

	void writeOff(BigDecimal amount, String reason, UUID userId) {
		this.status = Status.WRITTEN_OFF;
		this.writtenOffAmount = amount;
		this.writeOffReason = reason;
		this.writtenOffAt = Instant.now();
		this.writtenOffBy = userId;
		this.updatedAt = writtenOffAt;
	}

	private void requireDraft() {
		if (status != Status.DRAFT) {
			throw new IllegalStateException("Only drafts can change");
		}
	}

	private static <T> void replace(List<T> target, List<T> source) {
		// Leave an unchanged collection alone, so saving a draft does not rewrite every row.
		if (!target.equals(source)) {
			target.clear();
			target.addAll(source);
		}
	}

	/** What is still owed: the total less payments and credit notes. Only live invoices are owed. */
	public BigDecimal balance() {
		return status == Status.ISSUED ? total.subtract(amountPaid).subtract(amountCredited)
				: BigDecimal.ZERO.setScale(total.scale());
	}

	/** True once any payment or credit note has been applied. */
	public boolean hasSettlements() {
		return amountPaid.signum() != 0 || amountCredited.signum() != 0;
	}

	/** Applies part of a payment. The caller must hold a lock on this invoice. */
	public void applyPayment(BigDecimal amount) {
		requireOwed(amount);
		this.amountPaid = amountPaid.add(amount);
		this.updatedAt = Instant.now();
	}

	/** Takes back part of a reversed payment. The caller must hold a lock on this invoice. */
	public void removePayment(BigDecimal amount) {
		if (status != Status.ISSUED || amount.compareTo(amountPaid) > 0) {
			throw new IllegalStateException("Cannot remove more than was paid");
		}
		this.amountPaid = amountPaid.subtract(amount);
		this.updatedAt = Instant.now();
	}

	void applyCredit(BigDecimal amount) {
		requireOwed(amount);
		this.amountCredited = amountCredited.add(amount);
		this.updatedAt = Instant.now();
	}

	private void requireOwed(BigDecimal amount) {
		if (status != Status.ISSUED || amount.signum() <= 0 || amount.compareTo(balance()) > 0) {
			throw new IllegalStateException("Amount is not owed on this invoice");
		}
	}

	public BigDecimal getAmountPaid() {
		return amountPaid;
	}

	public BigDecimal getAmountCredited() {
		return amountCredited;
	}

	public UUID getId() {
		return id;
	}

	public UUID getOrganizationId() {
		return organizationId;
	}

	public UUID getCustomerId() {
		return customerId;
	}

	public Status getStatus() {
		return status;
	}

	public String getNumber() {
		return number;
	}

	public String getCurrency() {
		return currency;
	}

	public LocalDate getIssueDate() {
		return issueDate;
	}

	public LocalDate getDueDate() {
		return dueDate;
	}

	public String getReference() {
		return reference;
	}

	public String getNotes() {
		return notes;
	}

	public BigDecimal getSubtotal() {
		return subtotal;
	}

	public BigDecimal getDiscountTotal() {
		return discountTotal;
	}

	public BigDecimal getTaxTotal() {
		return taxTotal;
	}

	public BigDecimal getTotal() {
		return total;
	}

	public List<Line> getLines() {
		return List.copyOf(lines);
	}

	public List<LineTax> getLineTaxes() {
		return List.copyOf(lineTaxes);
	}

	public String getSellerSnapshot() {
		return sellerSnapshot;
	}

	public String getBuyerSnapshot() {
		return buyerSnapshot;
	}

	public Instant getIssuedAt() {
		return issuedAt;
	}

	public Instant getVoidedAt() {
		return voidedAt;
	}

	public String getVoidReason() {
		return voidReason;
	}

	public Instant getWrittenOffAt() {
		return writtenOffAt;
	}

	public BigDecimal getWrittenOffAmount() {
		return writtenOffAmount;
	}

	public String getWriteOffReason() {
		return writeOffReason;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	public long getVersion() {
		return version;
	}
}
